// Minimal system Vulkan capability probe for ModernCraftLauncher.
// Checks Vulkan API version and whether vkshim is required for missing
// VK_EXT_vertex_attribute_divisor or fillModeNonSolid.
#include <dlfcn.h>
#include <jni.h>
#include <stdbool.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <vulkan/vulkan.h>

#if defined(__aarch64__) || defined(__x86_64__)
#define SYSTEM_VK_PATH "/system/lib64/libvulkan.so"
#else
#define SYSTEM_VK_PATH "/system/lib/libvulkan.so"
#endif

// Returns bitmask:
// bit 0 (1): Vulkan available
// bit 1 (2): needs vkshim (missing EXT_vertex_attribute_divisor with KHR present, or missing fillModeNonSolid)
// upper 32 bits: VkPhysicalDeviceProperties.apiVersion
JNIEXPORT jlong JNICALL
Java_com_moderncraft_runtime_VulkanProbe_nativeProbe(JNIEnv *env, jclass clazz) {
    (void) env;
    (void) clazz;

    void *lib = dlopen(SYSTEM_VK_PATH, RTLD_LOCAL | RTLD_NOW);
    if (!lib) lib = dlopen("libvulkan.so", RTLD_LOCAL | RTLD_NOW);
    if (!lib) return 0;

    PFN_vkCreateInstance pCreateInstance = (PFN_vkCreateInstance) dlsym(lib, "vkCreateInstance");
    PFN_vkDestroyInstance pDestroyInstance = (PFN_vkDestroyInstance) dlsym(lib, "vkDestroyInstance");
    PFN_vkGetInstanceProcAddr pGipa = (PFN_vkGetInstanceProcAddr) dlsym(lib, "vkGetInstanceProcAddr");
    if (!pCreateInstance || !pDestroyInstance || !pGipa) {
        dlclose(lib);
        return 0;
    }

    VkApplicationInfo appInfo = {
            .sType = VK_STRUCTURE_TYPE_APPLICATION_INFO,
            .pApplicationName = "ModernCraftProbe",
            .applicationVersion = VK_MAKE_VERSION(1, 0, 0),
            .apiVersion = VK_API_VERSION_1_1
    };
    VkInstanceCreateInfo ci = {
            .sType = VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO,
            .pApplicationInfo = &appInfo
    };

    VkInstance instance = VK_NULL_HANDLE;
    if (pCreateInstance(&ci, NULL, &instance) != VK_SUCCESS || instance == VK_NULL_HANDLE) {
        dlclose(lib);
        return 0;
    }

    PFN_vkEnumeratePhysicalDevices pEnumDevs =
            (PFN_vkEnumeratePhysicalDevices) pGipa(instance, "vkEnumeratePhysicalDevices");
    PFN_vkGetPhysicalDeviceProperties pGetProps =
            (PFN_vkGetPhysicalDeviceProperties) pGipa(instance, "vkGetPhysicalDeviceProperties");
    PFN_vkGetPhysicalDeviceFeatures pGetFeats =
            (PFN_vkGetPhysicalDeviceFeatures) pGipa(instance, "vkGetPhysicalDeviceFeatures");
    PFN_vkEnumerateDeviceExtensionProperties pEnumExts =
            (PFN_vkEnumerateDeviceExtensionProperties) pGipa(instance, "vkEnumerateDeviceExtensionProperties");

    jlong result = 0;
    uint32_t devCount = 0;
    if (pEnumDevs && pGetProps && pGetFeats && pEnumExts &&
        pEnumDevs(instance, &devCount, NULL) == VK_SUCCESS && devCount > 0) {
        VkPhysicalDevice *devs = (VkPhysicalDevice *) calloc(devCount, sizeof(VkPhysicalDevice));
        if (devs && pEnumDevs(instance, &devCount, devs) == VK_SUCCESS) {
            VkPhysicalDevice gpu = devs[0];
            VkPhysicalDeviceProperties props;
            VkPhysicalDeviceFeatures feats;
            memset(&props, 0, sizeof(props));
            memset(&feats, 0, sizeof(feats));
            pGetProps(gpu, &props);
            pGetFeats(gpu, &feats);

            bool hasExtDivisor = false;
            bool hasKhrDivisor = false;
            uint32_t extCount = 0;
            if (pEnumExts(gpu, NULL, &extCount, NULL) == VK_SUCCESS && extCount > 0) {
                VkExtensionProperties *exts = (VkExtensionProperties *) calloc(extCount, sizeof(VkExtensionProperties));
                if (exts && pEnumExts(gpu, NULL, &extCount, exts) == VK_SUCCESS) {
                    for (uint32_t i = 0; i < extCount; i++) {
                        if (strcmp(exts[i].extensionName, "VK_EXT_vertex_attribute_divisor") == 0) {
                            hasExtDivisor = true;
                        } else if (strcmp(exts[i].extensionName, "VK_KHR_vertex_attribute_divisor") == 0) {
                            hasKhrDivisor = true;
                        }
                    }
                }
                free(exts);
            }

            bool needsShim = (!hasExtDivisor && hasKhrDivisor) || (feats.fillModeNonSolid == VK_FALSE);
            jlong flags = 1LL | (needsShim ? 2LL : 0LL);
            result = ((jlong) props.apiVersion << 32) | flags;
        }
        free(devs);
    }

    pDestroyInstance(instance, NULL);
    dlclose(lib);
    return result;
}
