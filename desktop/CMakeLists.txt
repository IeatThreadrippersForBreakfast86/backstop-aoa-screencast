cmake_minimum_required(VERSION 3.16)
project(backstop_aoa_screencast VERSION 1.2.0 LANGUAGES CXX)

if(APPLE)
    message(FATAL_ERROR "Backstop AOA Screencast does not support macOS as a receiver.")
endif()

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_CXX_EXTENSIONS OFF)
set(CMAKE_AUTOMOC ON)
set(CMAKE_INCLUDE_CURRENT_DIR ON)

find_package(Qt6 6.2 REQUIRED COMPONENTS Widgets)

# D-Bus is only used on Linux/BSD to inhibit the screensaver. Windows uses the
# Win32 execution-state API instead. A Qt build without DBus still works: the
# systemd-inhibit and xscreensaver fallbacks stay available.
option(BACKSTOP_NO_DBUS "Build without Qt D-Bus (screensaver inhibit fallback only)" OFF)
set(BACKSTOP_HAVE_DBUS OFF)
if(NOT BACKSTOP_NO_DBUS AND UNIX AND NOT APPLE AND NOT WIN32)
    find_package(Qt6 QUIET COMPONENTS DBus)
    if(TARGET Qt6::DBus)
        set(BACKSTOP_HAVE_DBUS ON)
    endif()
endif()

find_package(PkgConfig QUIET)

# --- libusb 1.0 ------------------------------------------------------------
if(PkgConfig_FOUND)
    pkg_check_modules(LIBUSB QUIET IMPORTED_TARGET libusb-1.0)
endif()
if(TARGET PkgConfig::LIBUSB)
    set(BACKSTOP_LIBUSB PkgConfig::LIBUSB)
else()
    find_path(BACKSTOP_LIBUSB_INCLUDE_DIR NAMES libusb.h PATH_SUFFIXES libusb-1.0
        HINTS ${LIBUSB_ROOT} $ENV{LIBUSB_ROOT} $ENV{CMAKE_PREFIX_PATH})
    find_library(BACKSTOP_LIBUSB_LIBRARY NAMES usb-1.0 libusb-1.0 libusb
        HINTS ${LIBUSB_ROOT} $ENV{LIBUSB_ROOT} $ENV{CMAKE_PREFIX_PATH} PATH_SUFFIXES lib)
    if(NOT BACKSTOP_LIBUSB_INCLUDE_DIR OR NOT BACKSTOP_LIBUSB_LIBRARY)
        message(FATAL_ERROR
            "libusb 1.0 was not found. Install its development package, or set LIBUSB_ROOT.")
    endif()
    add_library(backstop_libusb UNKNOWN IMPORTED)
    set_target_properties(backstop_libusb PROPERTIES
        IMPORTED_LOCATION "${BACKSTOP_LIBUSB_LIBRARY}"
        INTERFACE_INCLUDE_DIRECTORIES "${BACKSTOP_LIBUSB_INCLUDE_DIR}")
    set(BACKSTOP_LIBUSB backstop_libusb)
endif()

# --- FFmpeg (LGPL build: libavcodec, libavutil, libswscale) ----------------
set(BACKSTOP_FFMPEG_TARGETS "")
foreach(component IN ITEMS avcodec avutil swscale)
    string(TOUPPER "${component}" COMPONENT_UPPER)
    set(HEADER_NAME "${component}.h")
    set(FOUND_TARGET OFF)
    if(PkgConfig_FOUND)
        pkg_check_modules(${COMPONENT_UPPER} QUIET IMPORTED_TARGET lib${component})
        if(TARGET PkgConfig::${COMPONENT_UPPER})
            list(APPEND BACKSTOP_FFMPEG_TARGETS PkgConfig::${COMPONENT_UPPER})
            set(FOUND_TARGET ON)
        endif()
    endif()
    if(NOT FOUND_TARGET)
        find_path(BACKSTOP_${COMPONENT_UPPER}_INCLUDE_DIR
            NAMES lib${component}/${HEADER_NAME}
            HINTS ${FFMPEG_ROOT} $ENV{FFMPEG_ROOT} $ENV{FFMPEG_PREFIX} $ENV{CMAKE_PREFIX_PATH}
            PATH_SUFFIXES include)
        find_library(BACKSTOP_${COMPONENT_UPPER}_LIBRARY NAMES ${component}
            HINTS ${FFMPEG_ROOT} $ENV{FFMPEG_ROOT} $ENV{FFMPEG_PREFIX} $ENV{CMAKE_PREFIX_PATH}
            PATH_SUFFIXES lib)
        if(NOT BACKSTOP_${COMPONENT_UPPER}_INCLUDE_DIR OR NOT BACKSTOP_${COMPONENT_UPPER}_LIBRARY)
            message(FATAL_ERROR
                "FFmpeg component lib${component} was not found. Build it with "
                "scripts/build-ffmpeg-lgpl.sh, or set FFMPEG_ROOT to its install prefix.")
        endif()
        add_library(backstop_${component} UNKNOWN IMPORTED)
        set_target_properties(backstop_${component} PROPERTIES
            IMPORTED_LOCATION "${BACKSTOP_${COMPONENT_UPPER}_LIBRARY}"
            INTERFACE_INCLUDE_DIRECTORIES "${BACKSTOP_${COMPONENT_UPPER}_INCLUDE_DIR}")
        list(APPEND BACKSTOP_FFMPEG_TARGETS backstop_${component})
    endif()
endforeach()

add_executable(backstop-aoa-screencast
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

target_include_directories(backstop-aoa-screencast PRIVATE src)
target_link_libraries(backstop-aoa-screencast PRIVATE
    Qt6::Widgets
    ${BACKSTOP_LIBUSB}
    ${BACKSTOP_FFMPEG_TARGETS}
)

if(BACKSTOP_HAVE_DBUS)
    target_link_libraries(backstop-aoa-screencast PRIVATE Qt6::DBus)
    target_compile_definitions(backstop-aoa-screencast PRIVATE BACKSTOP_HAVE_DBUS=1)
endif()

if(WIN32)
    # Keep <windows.h> from defining min/max macros that break Qt and STL code.
    target_compile_definitions(backstop-aoa-screencast PRIVATE NOMINMAX WIN32_LEAN_AND_MEAN)
endif()

if(MSVC)
    target_compile_options(backstop-aoa-screencast PRIVATE /utf-8 /W3)
else()
    target_compile_options(backstop-aoa-screencast PRIVATE -Wall -Wextra -Wno-unused-parameter)
endif()

install(TARGETS backstop-aoa-screencast RUNTIME DESTINATION bin)
if(CMAKE_SYSTEM_NAME STREQUAL "Linux")
    install(FILES udev/99-backstop-aoa-screencast.rules DESTINATION share/backstop-aoa-screencast)
endif()
