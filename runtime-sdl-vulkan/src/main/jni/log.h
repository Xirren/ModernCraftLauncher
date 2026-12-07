#ifndef MCL_LOG_H
#define MCL_LOG_H

#include <android/log.h>
#include <stdio.h>

#define MCL_TAG "ModernCraft"
#define MCL_LOG(fmt, ...) do { \
    __android_log_print(ANDROID_LOG_INFO, MCL_TAG, fmt, ##__VA_ARGS__); \
    printf("[MCL] " fmt "\n", ##__VA_ARGS__); \
} while (0)

#define MCL_ERR(fmt, ...) do { \
    __android_log_print(ANDROID_LOG_ERROR, MCL_TAG, fmt, ##__VA_ARGS__); \
    printf("[MCL ERROR] " fmt "\n", ##__VA_ARGS__); \
} while (0)

// Compatibility aliases for reused FCL files (e.g., vkshim.c)
#define FCL_LOG(fmt, ...) MCL_LOG(fmt, ##__VA_ARGS__)
#define FCL_INTERNAL_LOG(fmt, ...) __android_log_print(ANDROID_LOG_ERROR, MCL_TAG, fmt, ##__VA_ARGS__)

#endif // MCL_LOG_H
