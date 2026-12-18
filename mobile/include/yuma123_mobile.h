#pragma once
#ifdef __cplusplus
extern "C" {
#endif
// One process-wide agent. Supply the modules directory and a private directory
// owned by the app. Start is asynchronous.
enum { YM_IDLE, YM_STARTING, YM_READY, YM_STOPPING };
int ym_start(const char *modules, const char *directory);
int ym_start_ssh(const char *modules, const char *directory, const char *key, int port);
// UTF-8 password bytes are copied before returning. Zero length disables password login.
int ym_start_auth(const char *modules, const char *directory, const char *key, int port,
                  const char *password, int length);
// Idle timeout in seconds. Zero disables automatic idle disconnects.
int ym_start_configured(const char *modules, const char *directory, const char *key,
                        int port, const char *password, int length, int idle_seconds);
int ym_port(void);
const char *ym_fingerprint(void);
// Caller frees the returned text. NULL indicates an enumeration failure.
char *ym_ipv4_interfaces(void);

enum { YM_REAR = 1, YM_FRONT = 2 };
// Capture parameters passed synchronously to the platform provider.
typedef struct {
    int focus; // -1 for automatic, otherwise 0 (far) to 1000 (near)
    int focus_mm; // -1 when unset, 0 for infinity
    int iso, shutter_us; // both zero for automatic exposure
    int zoom_percent;
    int width, height;
} ym_camera_settings;
// Report detected hardware independently of permission to capture.
void ym_camera_inventory(int lenses);
enum { YM_UNCALIBRATED, YM_APPROXIMATE, YM_CALIBRATED };
void ym_camera_focus_range(int lens, int calibration, int minimum_mm);
// Space-separated WIDTHxHEIGHT values from the platform camera inventory.
void ym_camera_resolutions(int lens, const char *sizes);
// Grant access to selected cameras for this run. Zero revokes it.
void ym_camera_enable(int lenses);
int ym_camera_allowed(int lens);
void ym_stop(void);
int ym_status(void); // negative on error
#ifdef __cplusplus
}
#endif
