#include <stdatomic.h>
#include <stdlib.h>
#include "yuma123_mobile.h"
#include "procdefs.h"
#include "agt.h"
#include "agt_util.h"
#include "camera.h"
#include "val_util.h"

#define MODEL ((const xmlChar *)"lsi-camera")
#define TAG(s) ((const xmlChar *)(s))

// The UI changes grants while the single agent worker is in a capture.
// Change the generation even when disabling and re-enabling the same lens.
static atomic_uint grant;
static atomic_int inventory;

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

static status_t get_image(ses_cb_t *session, getcb_mode_t mode,
                          val_value_t *node, val_value_t *result) {
    node->cachetime = 0;
    val_value_t *name = val_find_child(node->parent, MODEL, TAG("name"));
    if (!name || mode != GETCB_GET_VALUE) return ERR_NCX_SKIPPED;
    int lens = xmlStrEqual(VAL_STR(name), TAG("rear")) ? YM_REAR : YM_FRONT;
    unsigned ticket = atomic_load(&grant);
    if (!(ticket & lens) || ym_status() != YM_READY) return ERR_NCX_SKIPPED;
    unsigned char *bytes = NULL;
    int length = ym_capture_jpeg(lens, &bytes);
    if (!bytes || length <= 0 || length > 4 * 1024 * 1024 ||
        ticket != atomic_load(&grant) || ym_status() != YM_READY) {
        free(bytes);
        return ERR_NCX_SKIPPED;
    }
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
    if (!image) return ERR_NCX_DEF_NOT_FOUND;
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
        if (!ym_camera_allowed(lens)) continue;
        val_value_t *leaf = val_new_value();
        if (!leaf) return ERR_INTERNAL_MEM;
        val_init_virtual(leaf, get_image, image);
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
    return NO_ERR;
}
