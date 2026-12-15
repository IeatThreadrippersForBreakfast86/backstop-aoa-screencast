cmake_minimum_required(VERSION 3.16)
project(pixelcast_desktop VERSION 1.1.3 LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_CXX_EXTENSIONS OFF)
set(CMAKE_AUTOMOC ON)
set(CMAKE_INCLUDE_CURRENT_DIR ON)

find_package(Qt6 6.2 REQUIRED COMPONENTS Widgets DBus)
find_package(PkgConfig REQUIRED)

pkg_check_modules(LIBUSB REQUIRED IMPORTED_TARGET libusb-1.0)
pkg_check_modules(AVCODEC REQUIRED IMPORTED_TARGET libavcodec)
pkg_check_modules(AVUTIL REQUIRED IMPORTED_TARGET libavutil)
pkg_check_modules(SWSCALE REQUIRED IMPORTED_TARGET libswscale)

add_executable(pixelcast-desktop
    src/main.cpp
    src/MainWindow.cpp
    src/VideoWidget.cpp
    src/CastSession.cpp
    src/Awake.cpp
    src/UsbAoa.cpp
    src/H264Decoder.cpp
    src/MainWindow.h
    src/VideoWidget.h
    src/CastSession.h
    src/Awake.h
    src/UsbAoa.h
    src/H264Decoder.h
    src/Protocol.h
)

target_include_directories(pixelcast-desktop PRIVATE src)
target_link_libraries(pixelcast-desktop PRIVATE
    Qt6::Widgets
    Qt6::DBus
    PkgConfig::LIBUSB
    PkgConfig::AVCODEC
    PkgConfig::AVUTIL
    PkgConfig::SWSCALE
)
target_compile_options(pixelcast-desktop PRIVATE -Wall -Wextra -Wno-unused-parameter)

install(TARGETS pixelcast-desktop RUNTIME DESTINATION bin)
install(FILES udev/99-pixelcast.rules DESTINATION share/pixelcast)
