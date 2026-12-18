#pragma once
#include "ncx.h"

status_t ym_camera_init(ncx_module_t *module);
// Implemented by each platform. Return the byte count and a malloc-owned JPEG.
int ym_capture_jpeg(int lens, unsigned char **bytes);
