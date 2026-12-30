#pragma once

#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <ctype.h>

typedef struct {
    unsigned int priority;
    unsigned int feature;
    unsigned int vendor;
    unsigned int updates[16];
    unsigned int build;
} JavaVersion;

static unsigned int javaVendor(char *name) {
    for (char *p = name; *p; ++p) *p = (char)tolower((unsigned char)*p);
    if (strstr(name, "graalvm")) return 5;
    if (strstr(name, "jetbrains")) return 4;
    if (strstr(name, "azul")) return 3;
    if (strstr(name, "oracle")) return 2;
    if (strstr(name, "eclipse adoptium")) return 1;
    return 0;
}

static int parseJavaVersion(const char *text, JavaVersion *version) {
    for (size_t i = 0;; i++) {
        size_t n = strspn(text, "0123456789");
        if (!n || n > 9 || i > sizeof(version->updates) / sizeof(version->updates[0])) return 0;
        unsigned int number = (unsigned int)strtoul(text, NULL, 10);
        if (i == 0) version->feature = number;
        else version->updates[i - 1] = number;
        text += n;
        if (*text != '.') break;
        ++text;
    }
    if (version->feature < 17 || (*text && *text != '-' && *text != '+')) return 0;
    version->priority = *text == '-' ? 1 : (version->feature - 17) % 4 == 0 ? 3 : 2;
    return 1;
}

static int readJavaVersion(FILE *release, JavaVersion *version) {
    int arch = 0, graal = 0;
    memset(version, 0, sizeof(*version));
    char line[512];
    while (fgets(line, sizeof(line), release)) {
        char *value = strstr(line, "=\"");
        if (!value) continue;
        *value = '\0';
        value += 2;
        char *end = strchr(value, '"');
        if (!end) continue;
        *end = '\0';
        if (!strcmp(line, "JAVA_VERSION")) {
            if (!parseJavaVersion(value, version)) return 0;
        } else if (!strcmp(line, "JAVA_RUNTIME_VERSION")) {
            const char *build = strchr(value, '+');
            if (build) version->build = (unsigned int)strtoul(build + 1, NULL, 10);
        } else if (!strcmp(line, "GRAALVM_VERSION")) {
            graal = value[strspn(value, " \t")] != '\0';
        } else if (!strcmp(line, "IMPLEMENTOR")) {
            version->vendor = javaVendor(value);
        } else if (!strcmp(line, "OS_ARCH")) {
#if defined(_M_ARM64) || defined(__aarch64__) || defined(__arm64__)
            arch = !strcmp(value, "aarch64") || !strcmp(value, "arm64");
#else
            arch = !strcmp(value, "x86_64") || !strcmp(value, "amd64");
#endif
        }
    }
    if (graal) version->vendor = 5;
    return arch && version->priority;
}

static int compareJavaVersions(const JavaVersion *a, const JavaVersion *b) {
    if (a->priority != b->priority) return a->priority > b->priority ? 1 : -1;
    if (a->feature != b->feature) return a->feature > b->feature ? 1 : -1;
    if (a->vendor != b->vendor) return a->vendor > b->vendor ? 1 : -1;
    for (size_t i = 0; i < sizeof(a->updates) / sizeof(a->updates[0]); i++) {
        if (a->updates[i] != b->updates[i]) return a->updates[i] > b->updates[i] ? 1 : -1;
    }
    return (a->build > b->build) - (a->build < b->build);
}
