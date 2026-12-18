#pragma once
#include "ncx.h"
#include "yuma123_mobile.h"

status_t ym_camera_init(ncx_module_t *module);
// observed_focus holds two integers: normalized position and distance in mm.
// Each starts at -1 for unavailable data.
// Implemented by each platform. Return the byte count and a malloc-owned JPEG.
int ym_capture_jpeg(int lens, const ym_camera_settings *settings,
                    int *observed_focus, unsigned char **bytes);
