#pragma once
#ifdef __cplusplus
extern "C" {
#endif
// One process-wide agent. Supply the modules directory and a private directory
// owned by the app. Start is asynchronous.
enum { YM_IDLE, YM_STARTING, YM_READY, YM_STOPPING };
int ym_start(const char *modules, const char *directory);
int ym_start_ssh(const char *modules, const char *directory, const char *key, int port);
int ym_port(void);
const char *ym_fingerprint(void);
void ym_stop(void);
int ym_status(void); // negative on error
#ifdef __cplusplus
}
#endif
