#import <AppKit/AppKit.h>
#include <unistd.h>

#if defined(__arm64__)
#define JVM_ARCH @"aarch64"
#define CPU_NAME @"Apple Silicon"
#else
#define JVM_ARCH @"x86_64"
#define CPU_NAME @"Intel"
#endif

static BOOL compatible(NSString *home) {
    NSString *release = [NSString stringWithContentsOfFile:[home stringByAppendingPathComponent:@"release"]
                                                encoding:NSUTF8StringEncoding error:nil];
    BOOL version = NO, architecture = NO;
    for (NSString *line in [release componentsSeparatedByString:@"\n"]) {
        if ([line hasPrefix:@"JAVA_VERSION=\""]) version = [line substringFromIndex:14].integerValue >= 17;
        if ([line hasPrefix:@"OS_ARCH=\""]) {
            NSString *arch = [[line substringFromIndex:9] componentsSeparatedByString:@"\""].firstObject;
            architecture = [arch isEqual:JVM_ARCH] || ([arch isEqual:@"arm64"] && [JVM_ARCH isEqual:@"aarch64"])
                || ([arch isEqual:@"amd64"] && [JVM_ARCH isEqual:@"x86_64"]);
        }
    }
    return version && architecture;
}

static void collectJava(NSMutableOrderedSet<NSString *> *homes) {
    NSDictionary *env = NSProcessInfo.processInfo.environment;
    for (NSString *name in @[@"DLC_DESKTOP_JAVA_HOME", @"JAVA_HOME"]) {
        NSString *home = env[name];
        if (home.isAbsolutePath) [homes addObject:home];
    }
    NSTask *tool = [NSTask new];
    NSPipe *pipe = [NSPipe pipe];
    tool.executableURL = [NSURL fileURLWithPath:@"/usr/libexec/java_home"];
    tool.arguments = @[@"-X"];
    tool.standardOutput = pipe;
    tool.standardError = NSFileHandle.fileHandleWithNullDevice;
    if ([tool launchAndReturnError:nil]) {
        NSData *output = [pipe.fileHandleForReading readDataToEndOfFile];
        [tool waitUntilExit];
        NSArray *machines = [NSPropertyListSerialization propertyListWithData:output options:0 format:nil error:nil];
        for (NSDictionary *machine in machines) {
            NSString *home = machine[@"JVMHomePath"];
            if (home.isAbsolutePath) [homes addObject:home];
        }
    }
    for (NSString *folder in [env[@"PATH"] componentsSeparatedByString:@":"]) {
        if (!folder.isAbsolutePath) continue;
        NSString *java = [folder stringByAppendingPathComponent:@"java"].stringByResolvingSymlinksInPath;
        [homes addObject:java.stringByDeletingLastPathComponent.stringByDeletingLastPathComponent];
    }
    NSString *runtime = [NSHomeDirectory() stringByAppendingPathComponent:@"Library/Application Support/minecraft/runtime"];
    for (NSString *name in [NSFileManager.defaultManager contentsOfDirectoryAtPath:runtime error:nil]) {
        for (NSString *platform in @[@"mac-os-arm64", @"mac-os"]) {
            [homes addObject:[NSString pathWithComponents:@[runtime, name, platform, name, @"jre.bundle/Contents/Home"]]];
        }
    }
}

int main(int argc, char **argv) {
    @autoreleasepool {
        NSBundle *bundle = NSBundle.mainBundle;
        NSString *jar = [bundle pathForResource:@"desktop" ofType:@"jar"];
        NSString *icon = [bundle pathForResource:@"icon" ofType:@"icns"];
        NSMutableOrderedSet<NSString *> *homes = [NSMutableOrderedSet orderedSet];
        collectJava(homes);
        for (NSString *home in homes) {
            NSString *java = [home stringByAppendingPathComponent:@"bin/java"];
            if (!jar || ![NSFileManager.defaultManager isExecutableFileAtPath:java] || !compatible(home)) continue;
            NSArray *args = @[java, @"-XstartOnFirstThread", @"-Dfile.encoding=UTF-8", @"-Xdock:name=DLC Manager",
                              [@"-Xdock:icon=" stringByAppendingString:icon ?: @""],
                              @"-Dnucleus.optimization.idleGc=true", @"-Dnucleus.tao.partialRedraw=true",
                              @"-jar", jar];
            char **cmd = calloc(args.count + argc + 1, sizeof(*cmd));
            if (!cmd) return EXIT_FAILURE;
            size_t index = 0;
            for (NSString *arg in args) cmd[index++] = (char *)arg.fileSystemRepresentation;
            for (int i = 1; i < argc; i++) {
                if (i != 1 || strncmp(argv[i], "-psn_", 5) != 0) cmd[index++] = argv[i];
            }
            execv(java.fileSystemRepresentation, cmd);
            free(cmd);
        }
        BOOL zh = [NSLocale.preferredLanguages.firstObject hasPrefix:@"zh"];
        NSString *message = !jar ? (zh ? @"请重新安装 DLC 管理器。" : @"Please reinstall DLC Manager.")
            : [NSString stringWithFormat:zh ? @"请安装适用于 %@ 的 Java 17 或更高版本，然后重新打开 DLC 管理器。"
                : @"Install Java 17 or newer for %@, then reopen DLC Manager.", CPU_NAME];
        fprintf(stderr, "%s\n", message.UTF8String);
        if (argc == 2 && !strcmp(argv[1], "--self-test")) return EXIT_FAILURE;
        [NSApplication.sharedApplication activateIgnoringOtherApps:YES];
        NSAlert *alert = [NSAlert new];
        alert.messageText = @"DLC Manager";
        alert.informativeText = message;
        [alert runModal];
        return EXIT_FAILURE;
    }
}
