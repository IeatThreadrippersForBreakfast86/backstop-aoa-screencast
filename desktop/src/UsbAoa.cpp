#include "UsbAoa.h"

#include <libusb.h>

#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <sstream>

namespace pc {
namespace {

constexpr uint16_t kAoaGetProtocol = 51;
constexpr uint16_t kAoaSendString = 52;
constexpr uint16_t kAoaStart = 53;

constexpr uint8_t kRequestTypeHostToDevice = 0x40;
constexpr uint8_t kRequestTypeDeviceToHost = 0xC0;

constexpr uint16_t kGoogleVendorId = 0x18D1;
constexpr uint16_t kAccessoryPidBase = 0x2D00;
constexpr uint16_t kAccessoryPidLast = 0x2D05;

const char* kManufacturer = "Backstop";
const char* kModel = "Backstop AOA Screencast";
const char* kDescription = "Backstop AOA Screencast USB screen mirroring";
const char* kVersion = "2.0";
const char* kUri = "https://github.com/IeatThreadrippersForBreakfast86/backstop-aoa-screencast";
const char* kSerial = "backstop-01";

bool isAccessoryPid(uint16_t pid) {
    return pid >= kAccessoryPidBase && pid <= kAccessoryPidLast;
}

std::string openHint() {
#ifdef _WIN32
    // Windows has no built-in driver for the AOA vendor interface. WinUSB must be
    // bound to the phone before libusb can open it.
    return "install the WinUSB driver for the phone with Zadig (see docs/INSTALL.md)";
#else
    return "check the udev rule and your group membership (see docs/INSTALL.md)";
#endif
}

std::vector<uint16_t> allowedVendors() {
    std::vector<uint16_t> vendors{kGoogleVendorId};
    const char* env = std::getenv("BACKSTOP_VENDOR_IDS");
    if (env != nullptr) {
        std::string value(env);
        std::stringstream stream(value);
        std::string item;
        while (std::getline(stream, item, ',')) {
            if (item.empty()) continue;
            const unsigned long parsed = std::strtoul(item.c_str(), nullptr, 16);
            if (parsed > 0 && parsed <= 0xFFFF) vendors.push_back(static_cast<uint16_t>(parsed));
        }
    }
    return vendors;
}

bool vendorAllowed(uint16_t vid, const std::vector<uint16_t>& vendors) {
    for (uint16_t v : vendors) {
        if (v == vid) return true;
    }
    return false;
}

std::string productString(libusb_device_handle* handle, const libusb_device_descriptor& desc) {
    if (desc.iProduct == 0) return {};
    unsigned char buffer[256];
    const int rc = libusb_get_string_descriptor_ascii(handle, desc.iProduct, buffer, sizeof(buffer));
    if (rc <= 0) return {};
    return std::string(reinterpret_cast<char*>(buffer), static_cast<size_t>(rc));
}

std::string speedToLabel(int speed) {
    switch (speed) {
        case LIBUSB_SPEED_LOW:
            return "1.5 Mbit/s (Low Speed)";
        case LIBUSB_SPEED_FULL:
            return "12 Mbit/s (Full Speed)";
        case LIBUSB_SPEED_HIGH:
            return "480 Mbit/s (High Speed, USB 2.0)";
        case LIBUSB_SPEED_SUPER:
            return "5 Gbit/s (SuperSpeed, USB 3.0)";
        case LIBUSB_SPEED_SUPER_PLUS:
            return "10 Gbit/s (SuperSpeed+, USB 3.1)";
        default:
            return "unknown";
    }
}

int speedToMbit(int speed) {
    switch (speed) {
        case LIBUSB_SPEED_LOW:
            return 1;
        case LIBUSB_SPEED_FULL:
            return 12;
        case LIBUSB_SPEED_HIGH:
            return 480;
        case LIBUSB_SPEED_SUPER:
            return 5000;
        case LIBUSB_SPEED_SUPER_PLUS:
            return 10000;
        default:
            return 0;
    }
}

}  // namespace

UsbAoa::~UsbAoa() { shutdown(); }

bool UsbAoa::init(std::string& error) {
    if (context_ != nullptr) return true;
    const int rc = libusb_init(&context_);
    if (rc < 0) {
        error = std::string("libusb_init failed: ") + libusb_error_name(rc);
        context_ = nullptr;
        return false;
    }
    libusb_set_option(context_, LIBUSB_OPTION_LOG_LEVEL, LIBUSB_LOG_LEVEL_WARNING);
    return true;
}

void UsbAoa::shutdown() {
    closeDevice();
    if (context_ != nullptr) {
        libusb_exit(context_);
        context_ = nullptr;
    }
}

void UsbAoa::closeDevice() {
    if (device_ != nullptr) {
        if (interfaceNumber_ >= 0) {
            libusb_release_interface(device_, interfaceNumber_);
        }
        libusb_close(device_);
        device_ = nullptr;
    }
    interfaceNumber_ = -1;
    endpointIn_ = 0;
    endpointOut_ = 0;
    label_.clear();
}

int UsbAoa::openCandidate(libusb_device_handle* handle, uint8_t& epIn, uint8_t& epOut,
                          int& interfaceNumber) {
    libusb_device* device = libusb_get_device(handle);
    libusb_config_descriptor* config = nullptr;
    if (libusb_get_active_config_descriptor(device, &config) != 0) return -1;

    int result = -1;
    for (int i = 0; i < config->bNumInterfaces && result != 0; ++i) {
        const libusb_interface& iface = config->interface[i];
        for (int a = 0; a < iface.num_altsetting; ++a) {
            const libusb_interface_descriptor& id = iface.altsetting[a];
            if (id.bInterfaceClass != LIBUSB_CLASS_VENDOR_SPEC) continue;
            uint8_t candidateIn = 0;
            uint8_t candidateOut = 0;
            for (int e = 0; e < id.bNumEndpoints; ++e) {
                const libusb_endpoint_descriptor& ep = id.endpoint[e];
                if ((ep.bmAttributes & LIBUSB_TRANSFER_TYPE_MASK) != LIBUSB_TRANSFER_TYPE_BULK) continue;
                if ((ep.bEndpointAddress & LIBUSB_ENDPOINT_IN) != 0) {
                    candidateIn = ep.bEndpointAddress;
                } else {
                    candidateOut = ep.bEndpointAddress;
                }
            }
            if (candidateIn == 0 || candidateOut == 0) continue;

            if (libusb_claim_interface(handle, id.bInterfaceNumber) != 0) {
                if (libusb_kernel_driver_active(handle, id.bInterfaceNumber) == 1) {
                    libusb_detach_kernel_driver(handle, id.bInterfaceNumber);
                }
                if (libusb_claim_interface(handle, id.bInterfaceNumber) != 0) continue;
            }
            epIn = candidateIn;
            epOut = candidateOut;
            interfaceNumber = id.bInterfaceNumber;
            result = 0;
            break;
        }
    }
    libusb_free_config_descriptor(config);
    return result;
}

int UsbAoa::openAccessory(std::string& error, std::string& info) {
    if (context_ == nullptr) {
        error = "libusb is not initialised";
        return -1;
    }
    libusb_device** list = nullptr;
    const auto count = libusb_get_device_list(context_, &list);
    if (count < 0) {
        error = std::string("cannot list USB devices: ") + libusb_error_name(static_cast<int>(count));
        return -1;
    }

    int result = -1;
    bool sawAccessoryButLocked = false;
    for (auto i = 0; i < count; ++i) {
        libusb_device* device = list[i];
        libusb_device_descriptor desc{};
        if (libusb_get_device_descriptor(device, &desc) != 0) continue;
        if (!isAccessoryPid(desc.idProduct)) continue;

        libusb_device_handle* handle = nullptr;
        if (libusb_open(device, &handle) != 0) {
            sawAccessoryButLocked = true;
            continue;
        }

        uint8_t epIn = 0;
        uint8_t epOut = 0;
        int interfaceNumber = -1;
        if (openCandidate(handle, epIn, epOut, interfaceNumber) != 0) {
            sawAccessoryButLocked = true;
            libusb_close(handle);
            continue;
        }

        const int speed = libusb_get_device_speed(device);
        speedMbit_ = speedToMbit(speed);
        speedLabel_ = speedToLabel(speed);

        std::string product = productString(handle, desc);
        std::ostringstream label;
        label << "AOA accessory " << std::hex << desc.idVendor << ":" << desc.idProduct << std::dec;
        if (!product.empty()) label << " (" << product << ")";
        label_ = label.str();

        device_ = handle;
        endpointIn_ = epIn;
        endpointOut_ = epOut;
        interfaceNumber_ = interfaceNumber;

        std::ostringstream details;
        details << label_ << ", bulk IN 0x" << std::hex << static_cast<int>(epIn) << ", bulk OUT 0x"
                << static_cast<int>(epOut) << std::dec << ", " << speedLabel_;
        info = details.str();
        result = 0;
        break;
    }

    libusb_free_device_list(list, 1);
    if (result != 0) {
        if (sawAccessoryButLocked) {
            error = "found an AOA accessory but cannot open it; " + openHint();
        } else {
            error = "no AOA accessory found";
        }
    }
    return result;
}

int UsbAoa::switchPhoneToAccessory(std::string& error) {
    if (context_ == nullptr) {
        error = "libusb is not initialised";
        return -1;
    }
    const std::vector<uint16_t> vendors = allowedVendors();
    libusb_device** list = nullptr;
    const auto count = libusb_get_device_list(context_, &list);
    if (count < 0) {
        error = "cannot list USB devices";
        return -1;
    }

    int result = -1;
    std::string lastError = "no Android phone in normal USB mode found";
    for (auto i = 0; i < count; ++i) {
        libusb_device* device = list[i];
        libusb_device_descriptor desc{};
        if (libusb_get_device_descriptor(device, &desc) != 0) continue;
        if (isAccessoryPid(desc.idProduct)) continue;
        if (!vendorAllowed(desc.idVendor, vendors)) continue;

        libusb_device_handle* handle = nullptr;
        if (libusb_open(device, &handle) != 0) {
            lastError = "cannot open the phone; " + openHint();
            continue;
        }

        uint8_t protocol[2] = {0, 0};
        const int rc = libusb_control_transfer(handle, kRequestTypeDeviceToHost, kAoaGetProtocol,
                                               0, 0, protocol, 2, 1000);
        if (rc != 2) {
            lastError = std::string("AOA GET_PROTOCOL failed: ") + libusb_error_name(rc) +
                        " (set the phone USB preference to File transfer)";
            libusb_close(handle);
            continue;
        }
        if (protocol[0] < 1) {
            lastError = "the phone does not support AOA";
            libusb_close(handle);
            continue;
        }

        const char* strings[6] = {kManufacturer, kModel, kDescription, kVersion, kUri, kSerial};
        bool stringsOk = true;
        for (uint16_t index = 0; index < 6; ++index) {
            const char* value = strings[index];
            const int rcStr = libusb_control_transfer(
                handle, kRequestTypeHostToDevice, kAoaSendString, 0, index,
                reinterpret_cast<unsigned char*>(const_cast<char*>(value)),
                static_cast<uint16_t>(std::strlen(value) + 1), 1000);
            if (rcStr < 0) stringsOk = false;
        }
        if (!stringsOk) {
            lastError = "AOA SEND_STRING failed";
            libusb_close(handle);
            continue;
        }

        const int start = libusb_control_transfer(handle, kRequestTypeHostToDevice, kAoaStart, 0, 0,
                                                  nullptr, 0, 1000);
        libusb_close(handle);
        if (start < 0) {
            lastError = std::string("AOA ACCESSORY_START failed: ") + libusb_error_name(start);
            continue;
        }
        result = 0;
        break;
    }

    libusb_free_device_list(list, 1);
    if (result != 0) error = lastError;
    return result;
}

std::string UsbAoa::describeDevices() {
    if (context_ == nullptr) {
        std::string error;
        if (!init(error)) return error;
    }
    libusb_device** list = nullptr;
    const auto count = libusb_get_device_list(context_, &list);
    if (count < 0) return "cannot list USB devices";

    std::ostringstream out;
    for (auto i = 0; i < count; ++i) {
        libusb_device* device = list[i];
        libusb_device_descriptor desc{};
        if (libusb_get_device_descriptor(device, &desc) != 0) continue;
        const bool accessory = isAccessoryPid(desc.idProduct);
        const bool google = desc.idVendor == kGoogleVendorId;
        if (!accessory && !google) continue;
        char line[256];
        std::snprintf(line, sizeof(line), "%04x:%04x  bus %d address %d  %s%s\n", desc.idVendor,
                      desc.idProduct, libusb_get_bus_number(device),
                      libusb_get_device_address(device), speedToLabel(libusb_get_device_speed(device)).c_str(),
                      accessory ? "  [AOA accessory]" : "");
        out << line;
    }
    libusb_free_device_list(list, 1);
    if (out.str().empty()) out << "no Google USB devices found\n";
    return out.str();
}

}  // namespace pc
