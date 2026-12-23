// Preloaded into the engine process to give it a larger heap than an app gets.
//
// A process started with app_process asks the system properties how much memory its heap may take,
// and does so through one of two functions. Both are answered here from the environment first:
// PATCHWORK_PROP_dalvik.vm.heapsize=1536m makes dalvik.vm.heapsize read as 1536m.
//
// The technique comes from ReVanced Manager and Universal ReVanced Manager (GPLv3).

#include <cstdlib>
#include <cstring>
#include <dlfcn.h>
#include <string>

#define EXPORT extern "C" __attribute__((visibility("default")))

// android::base::GetProperty(const std::string&, const std::string&) in the C++ library of the platform
#define GET_PROPERTY _ZN7android4base11GetPropertyERKNSt3__112basic_stringIcNS1_11char_traitsIcEENS1_9allocatorIcEEEES9_
#define STRINGIFY(name) #name
#define NAME_OF(name) STRINGIFY(name)

// The layout of the platform's std::string, which the NDK gives another namespace but the same bytes
static_assert(sizeof(std::string) == 3 * sizeof(void *), "Unexpected std::string layout");

static const size_t MAX_VALUE = 92;

static const char *overrideOf(const char *key) {
    std::string name = "PATCHWORK_PROP_";
    name += key;
    return getenv(name.c_str());
}

EXPORT int property_get(const char *key, char *value, const char *fallback) {
    using Original = int (*)(const char *, char *, const char *);
    static auto original = reinterpret_cast<Original>(dlsym(RTLD_NEXT, "property_get"));

    const char *found = overrideOf(key);
    if (found == nullptr && original != nullptr) return original(key, value, fallback);
    if (found == nullptr) found = fallback == nullptr ? "" : fallback;
    size_t length = strnlen(found, MAX_VALUE - 1);
    memcpy(value, found, length);
    value[length] = '\0';
    return static_cast<int>(length);
}

EXPORT std::string GET_PROPERTY(const std::string &key, const std::string &fallback) {
    using Original = std::string (*)(const std::string &, const std::string &);
    static auto original = reinterpret_cast<Original>(dlsym(RTLD_NEXT, NAME_OF(GET_PROPERTY)));

    const char *found = overrideOf(key.c_str());
    if (found != nullptr) return std::string(found);
    return original != nullptr ? original(key, fallback) : fallback;
}
