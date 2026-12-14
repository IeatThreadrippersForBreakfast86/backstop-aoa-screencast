#pragma once

#include <cstdint>
#include <string>
#include <vector>

struct libusb_context;
struct libusb_device_handle;

namespace pc {

/**
 * Android Open Accessory 2.0 host side.
 *
 * The laptop is the USB host, so the laptop is the side that switches the phone into
 * accessory mode (AOA control requests 51, 52 and 53) and then talks to the accessory
 * interface with two bulk endpoints. The phone cannot trigger the switch by itself.
 */
class UsbAoa {
public:
    UsbAoa() = default;
    ~UsbAoa();

    UsbAoa(const UsbAoa&) = delete;
    UsbAoa& operator=(const UsbAoa&) = delete;

    bool init(std::string& error);
    void shutdown();

    /** Opens the accessory interface if an AOA accessory is present. 0 on success. */
    int openAccessory(std::string& error, std::string& info);

    /** Asks a connected phone (normal USB mode) to enter accessory mode. 0 on success. */
    int switchPhoneToAccessory(std::string& error);

    void closeDevice();
    bool isOpen() const { return device_ != nullptr; }

    libusb_context* context() const { return context_; }
    libusb_device_handle* handle() const { return device_; }
    uint8_t endpointIn() const { return endpointIn_; }
    uint8_t endpointOut() const { return endpointOut_; }
    int speedMbit() const { return speedMbit_; }
    const std::string& label() const { return label_; }
    const std::string& speedLabel() const { return speedLabel_; }

    /** Human readable list of Google USB devices found right now. Used by --probe. */
    std::string describeDevices();

private:
    int openCandidate(libusb_device_handle* handle, uint8_t& epIn, uint8_t& epOut,
                      int& interfaceNumber);

    libusb_context* context_ = nullptr;
    libusb_device_handle* device_ = nullptr;
    uint8_t endpointIn_ = 0;
    uint8_t endpointOut_ = 0;
    int interfaceNumber_ = -1;
    int speedMbit_ = 0;
    std::string speedLabel_ = "unknown";
    std::string label_;
};

}  // namespace pc
