#include <QApplication>
#include <QStringList>

#include <cstdio>
#include <cstring>
#include <string>

#include "CastSession.h"
#include "MainWindow.h"
#include "UsbAoa.h"

namespace {

bool hasFlag(int argc, char** argv, const char* flag) {
    for (int i = 1; i < argc; ++i) {
        if (std::strcmp(argv[i], flag) == 0) return true;
    }
    return false;
}

int runProbe() {
    pc::UsbAoa usb;
    std::string error;
    if (!usb.init(error)) {
        std::printf("USB init failed: %s\n", error.c_str());
        return 2;
    }
    std::printf("Backstop AOA Screencast USB probe\n");
    std::printf("%s", usb.describeDevices().c_str());
    std::string info;
    if (usb.openAccessory(error, info) == 0) {
        std::printf("Accessory: %s\n", info.c_str());
        usb.closeDevice();
        return 0;
    }
    std::printf("Accessory: not openable (%s)\n", error.c_str());
    return 0;
}

}  // namespace

int main(int argc, char** argv) {
    // The diagnostics must work without a display and without starting Qt.
    if (hasFlag(argc, argv, "--version")) {
        std::printf("Backstop AOA Screencast 1.2.0\n");
        return 0;
    }
    if (hasFlag(argc, argv, "--probe")) {
        return runProbe();
    }

    QApplication app(argc, argv);
    QApplication::setApplicationName(QStringLiteral("Backstop AOA Screencast"));
    QApplication::setApplicationVersion(QStringLiteral("1.2.0"));

    qRegisterMetaType<pc::FrameRef>("pc::FrameRef");
    qRegisterMetaType<pc::SessionStats>("pc::SessionStats");

    MainWindow window;
    window.show();
    return app.exec();
}
