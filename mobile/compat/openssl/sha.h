#pragma once
#include <stddef.h>
#define SHA_DIGEST_LENGTH 20
#ifdef __APPLE__
#include <CommonCrypto/CommonDigest.h>
#define SHA1(data,len,out) CC_SHA1(data,(CC_LONG)(len),out)
#else
unsigned char *SHA1(const void *, size_t, unsigned char *);
#endif
