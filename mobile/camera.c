#include <stdatomic.h>
#include <stdlib.h>
#include <pthread.h>
#include <stdio.h>
#include <string.h>
#include <stdint.h>
#include "yuma123_mobile.h"
#include "procdefs.h"
#include "agt.h"
#include "agt_cb.h"
#include "agt_util.h"
#include "camera.h"
#include "val_util.h"

#define MODEL ((const xmlChar *)"lsi-camera")
#define TAG(s) ((const xmlChar *)(s))

// The UI changes grants while the single agent worker is in a capture.
// Change the generation even when disabling and re-enabling the same lens.
static atomic_uint grant;
static atomic_int inventory;
static pthread_mutex_t inventory_lock = PTHREAD_MUTEX_INITIALIZER;
static char *sizes[YM_FRONT + 1];

typedef struct {
    int calibration;
    int minimum_mm;
} focus_range;
static focus_range ranges[YM_FRONT + 1];

void ym_camera_focus_range(int lens, int calibration, int minimum_mm) {
    if (lens != YM_REAR && lens != YM_FRONT) return;
    pthread_mutex_lock(&inventory_lock);
    ranges[lens] = (focus_range){calibration, minimum_mm};
    pthread_mutex_unlock(&inventory_lock);
}

static focus_range camera_range(int lens) {
    pthread_mutex_lock(&inventory_lock);
    focus_range range = ranges[lens];
    pthread_mutex_unlock(&inventory_lock);
    return range;
}

static status_t add_info(val_value_t *entry, const char *name, const char *text) {
    obj_template_t *obj = obj_find_child(entry->obj, TAG("lsi-camera-settings"), TAG(name));
    if (!obj) return ERR_NCX_DEF_NOT_FOUND;
    status_t res = NO_ERR;
    val_value_t *item = val_make_simval_obj(obj, TAG(text), &res);
    if (!item) return res != NO_ERR ? res : ERR_INTERNAL_MEM;
    val_add_child(item, entry);
    return res;
}

static status_t add_focus_range(val_value_t *entry, int lens) {
    focus_range range = camera_range(lens);
    const char *quality = range.calibration == YM_CALIBRATED ? "calibrated" :
                          range.calibration == YM_APPROXIMATE ? "approximate" : "uncalibrated";
    status_t res = add_info(entry, "focus-calibration", quality);
    if (res != NO_ERR || range.minimum_mm <= 0) return res;
    char text[16];
    snprintf(text, sizeof text, "%d", range.minimum_mm);
    res = add_info(entry, "minimum-focus-distance-mm", text);
    const char *leaf = "supported-focus-distance-mm";
    if (!res) res = add_info(entry, leaf, text);
    const int presets[] = {25, 50, 75, 100, 125, 150, 175, 200, 250, 300, 400, 500,
                           750, 1000, 1500, 2000, 3000, 5000, 10000, 20000, 50000, 100000};
    for (size_t i = 0; !res && i < sizeof presets / sizeof presets[0]; i++) {
        if (presets[i] <= range.minimum_mm) continue;
        snprintf(text, sizeof text, "%d", presets[i]);
        res = add_info(entry, leaf, text);
    }
    return res ? res : add_info(entry, leaf, "0");
}

void ym_camera_resolutions(int lens, const char *values) {
    if (lens != YM_REAR && lens != YM_FRONT) return;
    char *copy = strdup(values);
    pthread_mutex_lock(&inventory_lock);
    free(sizes[lens]);
    sizes[lens] = copy;
    pthread_mutex_unlock(&inventory_lock);
}

static char *camera_sizes(int lens) {
    pthread_mutex_lock(&inventory_lock);
    char *copy = strdup(sizes[lens] ? sizes[lens] : "");
    pthread_mutex_unlock(&inventory_lock);
    return copy;
}

// Resolve only the model default to a nearby size on devices without 1080p.
static int select_size(int lens, const char *desired, ym_camera_settings *settings) {
    char *list = camera_sizes(lens);
    if (!list) return 0;
    int64_t best = INT64_MAX;
    char *next = NULL;
    for (char *s = strtok_r(list, " ", &next); s; s = strtok_r(NULL, " ", &next)) {
        if (strcmp(desired, "1920x1080") && strcmp(desired, s)) continue;
        int w, h;
        if (sscanf(s, "%dx%d", &w, &h) != 2) continue;
        int64_t dx = w - 1920, dy = h - 1080;
        int64_t distance = dx * dx + dy * dy;
        if (distance < best) {
            best = distance;
            settings->width = w;
            settings->height = h;
        }
    }
    free(list);
    return best != INT64_MAX;
}

static status_t validate_distance(ses_cb_t *session, rpc_msg_t *msg, agt_cbtyp_t phase,
                                  op_editop_t op, val_value_t *value, val_value_t *old) {
    if (phase != AGT_CB_VALIDATE || !value ||
        op == OP_EDITOP_DELETE || op == OP_EDITOP_REMOVE) return NO_ERR;
    val_value_t *key = val_find_child(value->parent, TAG("lsi-camera-settings"), TAG("name"));
    if (!key) return ERR_NCX_INVALID_VALUE;
    int lens = xmlStrEqual(VAL_STR(key), TAG("rear")) ? YM_REAR : YM_FRONT;
    int minimum = camera_range(lens).minimum_mm;
    int mm = VAL_UINT(value);
    return minimum > 0 && (!mm || mm >= minimum) ? NO_ERR : ERR_NCX_INVALID_VALUE;
}

static status_t validate_resolution(ses_cb_t *session, rpc_msg_t *msg, agt_cbtyp_t phase,
                                    op_editop_t op, val_value_t *value, val_value_t *old) {
    if (phase != AGT_CB_VALIDATE || !value || !VAL_STR(value) ||
        op == OP_EDITOP_DELETE || op == OP_EDITOP_REMOVE) return NO_ERR;
    val_value_t *key = val_find_child(value->parent, TAG("lsi-camera-settings"), TAG("name"));
    if (!key) return ERR_NCX_INVALID_VALUE;
    int lens = xmlStrEqual(VAL_STR(key), TAG("rear")) ? YM_REAR : YM_FRONT;
    ym_camera_settings selected = {0};
    return select_size(lens, (const char *)VAL_STR(value), &selected)
           ? NO_ERR : ERR_NCX_INVALID_VALUE;
}

void ym_camera_inventory(int lenses) {
    atomic_store(&inventory, lenses & (YM_REAR | YM_FRONT));
}

void ym_camera_enable(int lenses) {
    unsigned previous = atomic_load(&grant);
    unsigned mask = ym_status() == YM_READY ? lenses & (YM_REAR | YM_FRONT) : 0;
    while (!atomic_compare_exchange_weak(&grant, &previous, ((previous + 4) & ~3u) | mask)) {}
}

int ym_camera_allowed(int lens) {
    return ym_status() == YM_READY && (atomic_load(&grant) & lens);
}

// Called only on the agent worker. Uncommitted candidate edits must never
// affect an image requested by another session.
static ym_camera_settings capture_settings(int lens, const xmlChar *name) {
    const xmlChar *model = TAG("lsi-camera-settings");
    ym_camera_settings settings = {.focus = -1, .focus_mm = -1, .zoom_percent = 100};
    cfg_template_t *running = cfg_get_config_id(NCX_CFGID_RUNNING);
    val_value_t *root = val_find_child(running->root, model, TAG("camera-settings"));
    const char *desired = "1920x1080";
    for (val_value_t *entry = root ? val_get_first_child(root) : NULL; entry;
         entry = val_get_next_child(entry)) {
        val_value_t *key = val_find_child(entry, model, TAG("name"));
        if (!key || !xmlStrEqual(name, VAL_STR(key))) continue;
        val_value_t *focus = val_find_child(entry, model, TAG("manual-focus"));
        val_value_t *zoom = val_find_child(entry, model, TAG("zoom-percent"));
        val_value_t *exposure = val_find_child(entry, model, TAG("manual-exposure"));
        val_value_t *size = val_find_child(entry, model, TAG("resolution"));
        if (size) desired = (const char *)VAL_STR(size);
        val_value_t *distance = val_find_child(entry, model, TAG("focus-distance-mm"));
        if (distance) settings.focus_mm = VAL_UINT(distance);
        if (focus) settings.focus = VAL_UINT(focus);
        if (zoom) settings.zoom_percent = VAL_UINT(zoom);
        if (exposure) {
            val_value_t *iso = val_find_child(exposure, model, TAG("iso"));
            val_value_t *time = val_find_child(exposure, model, TAG("shutter-speed"));
            if (iso && time) {
                settings.iso = VAL_UINT(iso);
                settings.shutter_us = VAL_UINT(time);
            }
        }
        break;
    }
    select_size(lens, desired, &settings);
    return settings;
}

// Only the agent worker accesses these samples. A new sharing grant
// invalidates the previous samples even if the same lens is re-enabled.
static struct {
    unsigned ticket;
    int position, mm;
} last_focus[YM_FRONT + 1];

static status_t get_focus(ses_cb_t *session, getcb_mode_t mode,
                          val_value_t *node, val_value_t *result) {
    node->cachetime = 0;
    val_value_t *name = val_find_child(node->parent, MODEL, TAG("name"));
    if (!name || mode != GETCB_GET_VALUE) return ERR_NCX_SKIPPED;
    int lens = xmlStrEqual(VAL_STR(name), TAG("rear")) ? YM_REAR : YM_FRONT;
    if (!ym_camera_allowed(lens) || last_focus[lens].ticket != atomic_load(&grant) ||
        last_focus[lens].position < 0 || last_focus[lens].position > 1000)
        return ERR_NCX_SKIPPED;
    int reading = xmlStrEqual(node->name, TAG("last-focus-distance-mm"))
                  ? last_focus[lens].mm : last_focus[lens].position;
    if (reading < 0) return ERR_NCX_SKIPPED;
    VAL_UINT(result) = reading;
    return NO_ERR;
}

static status_t get_image(ses_cb_t *session, getcb_mode_t mode,
                          val_value_t *node, val_value_t *result) {
    node->cachetime = 0;
    val_value_t *name = val_find_child(node->parent, MODEL, TAG("name"));
    if (!name || mode != GETCB_GET_VALUE) return ERR_NCX_SKIPPED;
    int lens = xmlStrEqual(VAL_STR(name), TAG("rear")) ? YM_REAR : YM_FRONT;
    unsigned ticket = atomic_load(&grant);
    if (!(ticket & lens) || ym_status() != YM_READY) return ERR_NCX_SKIPPED;
    unsigned char *bytes = NULL;
    ym_camera_settings settings = capture_settings(lens, VAL_STR(name));
    if (!settings.width) return ERR_NCX_SKIPPED;
    int observed_focus[2] = {-1, -1};
    int length = ym_capture_jpeg(lens, &settings, observed_focus, &bytes);
    if (!bytes || length <= 0 || length > 4 * 1024 * 1024 ||
        ticket != atomic_load(&grant) || ym_status() != YM_READY) {
        free(bytes);
        return ERR_NCX_SKIPPED;
    }
    last_focus[lens].ticket = ticket;
    last_focus[lens].position = observed_focus[0];
    last_focus[lens].mm = observed_focus[1];
    result->v.binary.ustr = bytes;
    result->v.binary.ustrlen = result->v.binary.ubufflen = length;
    return NO_ERR;
}

static status_t get_cameras(ses_cb_t *session, getcb_mode_t mode,
                            val_value_t *node, val_value_t *result) {
    node->cachetime = 0;
    unsigned mask = atomic_load(&inventory);
    if (!mask || mode != GETCB_GET_VALUE) return ERR_NCX_SKIPPED;
    obj_template_t *list = obj_find_child(node->obj, MODEL, TAG("camera"));
    obj_template_t *image = list ? obj_find_child(list, MODEL, TAG("image")) : NULL;
    obj_template_t *focus = list ? obj_find_child(list, TAG("lsi-camera-settings"), TAG("last-focus")) : NULL;
    obj_template_t *size = list ? obj_find_child(list, TAG("lsi-camera-settings"), TAG("supported-resolution")) : NULL;
    obj_template_t *distance = list ? obj_find_child(list, TAG("lsi-camera-settings"), TAG("last-focus-distance-mm")) : NULL;
    if (!image || !focus || !size || !distance) return ERR_NCX_DEF_NOT_FOUND;
    for (int lens = YM_REAR; lens <= YM_FRONT; lens <<= 1) {
        if (!(mask & lens)) continue;
        val_value_t *entry = val_new_value();
        if (!entry) return ERR_INTERNAL_MEM;
        val_init_from_template(entry, list);
        val_add_child(entry, result);
        status_t res = NO_ERR;
        val_value_t *name = agt_make_leaf(list, TAG("name"),
            lens == YM_REAR ? TAG("rear") : TAG("front"), &res);
        if (name) val_add_child(name, entry);
        if (res != NO_ERR) return res;
        if (!name) return ERR_INTERNAL_MEM;
        res = val_gen_index_chain(list, entry);
        if (res != NO_ERR) return res;
        char *values = camera_sizes(lens);
        if (!values) return ERR_INTERNAL_MEM;
        char *next = NULL;
        for (char *s = strtok_r(values, " ", &next); s; s = strtok_r(NULL, " ", &next)) {
            val_value_t *item = val_make_simval_obj(size, TAG(s), &res);
            if (!item || res != NO_ERR) {
                free(values);
                return res != NO_ERR ? res : ERR_INTERNAL_MEM;
            }
            val_add_child(item, entry);
        }
        free(values);
        res = add_focus_range(entry, lens);
        if (res != NO_ERR) return res;
        if (!ym_camera_allowed(lens)) continue;
        val_value_t *leaf = val_new_value();
        if (!leaf) return ERR_INTERNAL_MEM;
        val_init_virtual(leaf, get_image, image);
        val_add_child(leaf, entry);
        leaf = val_new_value();
        if (!leaf) return ERR_INTERNAL_MEM;
        val_init_virtual(leaf, get_focus, focus);
        val_add_child(leaf, entry);
        leaf = val_new_value();
        if (!leaf) return ERR_INTERNAL_MEM;
        val_init_virtual(leaf, get_focus, distance);
        val_add_child(leaf, entry);
    }
    return NO_ERR;
}

status_t ym_camera_init(ncx_module_t *module) {
    cfg_template_t *running = cfg_get_config_id(NCX_CFGID_RUNNING);
    obj_template_t *obj = ncx_find_object(module, TAG("cameras"));
    if (!obj || !running || !running->root) return ERR_NCX_DEF_NOT_FOUND;
    val_value_t *node = val_new_value();
    if (!node) return ERR_INTERNAL_MEM;
    val_init_virtual(node, get_cameras, obj);
    val_add_child(node, running->root);
    status_t res = agt_cb_register_callback(TAG("lsi-camera-settings"),
        TAG("/camera-settings/camera/focus-distance-mm"), NULL, validate_distance);
    if (res != NO_ERR) return res;
    return agt_cb_register_callback(TAG("lsi-camera-settings"),
        TAG("/camera-settings/camera/resolution"), NULL, validate_resolution);
}
