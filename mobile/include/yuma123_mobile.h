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
// Report detected hardware independently of permission to capture.
void ym_camera_inventory(int lenses);
// Grant access to selected cameras for this run. Zero revokes it.
void ym_camera_enable(int lenses);
int ym_camera_allowed(int lens);
void ym_stop(void);
int ym_status(void); // negative on error
#ifdef __cplusplus
}
#endif
