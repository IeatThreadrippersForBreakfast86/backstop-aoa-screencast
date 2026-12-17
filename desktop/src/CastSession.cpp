#include "CastSession.h"

#include "H264Decoder.h"
#include "Protocol.h"
#include "UsbAoa.h"

#include <libusb.h>

#include <QDebug>

#include <atomic>
#include <chrono>
#include <cstring>
#include <mutex>
#include <new>
#include <string>
#include <thread>
#include <vector>

namespace pc {
namespace {

constexpr int kReadsInFlight = 8;
constexpr int kReadSize = 64 * 1024;
constexpr qint64 kHelloRetryUs = 500 * 1000;
constexpr qint64 kPingIntervalUs = 1000 * 1000;
constexpr qint64 kStatsIntervalUs = 500 * 1000;
constexpr qint64 kKeyframeRetryUs = 1000 * 1000;
constexpr qint64 kStallUs = 1500 * 1000;

qint64 monoUs() {
    return std::chrono::duration_cast<std::chrono::microseconds>(
               std::chrono::steady_clock::now().time_since_epoch())
        .count();
}

size_t boundedTextLength(const char* text, size_t maxLength) {
    const void* end = std::memchr(text, 0, maxLength);
    if (end == nullptr) return maxLength;
    return static_cast<size_t>(static_cast<const char*>(end) - text);
}

struct FramePool {
    struct Slot {
        std::shared_ptr<QImage> image;
        bool busy = false;
    };
    std::mutex mutex;
    // Not named "slots": moc treats that identifier as the Qt keyword.
    std::vector<Slot> entries;
};

}  // namespace

class Worker : public QObject {
    Q_OBJECT
public:
    explicit Worker(QObject* parent = nullptr) : QObject(parent), pool_(std::make_shared<FramePool>()) {}
    ~Worker() override { decoder_.close(); }

    void requestStop() { stop_ = true; }
    void requestReconnect() { reconnect_ = true; }

    // Called by the QThread::started signal. Not a Qt slot, so no slots section here.
    void run();

signals:
    void frame(pc::FrameRef frame);
    void stats(pc::SessionStats stats);

private:
    void setStatus(const QString& status);
    void publishStats(qint64 now);
    void fail(const QString& message);

    void submitReads();
    void cancelReads();
    static void transferCallback(libusb_transfer* transfer);
    void onTransfer(libusb_transfer* transfer);
    void streamLoop();
    void sleepInterruptible(int milliseconds);

    void handleMessage(uint8_t type, const uint8_t* payload, uint32_t length);
    void handleVideo(const uint8_t* payload, uint32_t length);
    void handleHelloAck(const uint8_t* payload, uint32_t length);
    void handleConfig(const uint8_t* payload, uint32_t length);
    void handlePong(const uint8_t* payload, uint32_t length);

    void sendHello();
    void sendPing();
    void requestKeyframe();
    bool writeMessage(uint8_t type, const std::vector<uint8_t>& payload);

    std::shared_ptr<QImage> acquireImage();

    UsbAoa usb_;
    StreamParser parser_;
    H264Decoder decoder_;
    std::shared_ptr<FramePool> pool_;

    std::atomic<bool> stop_{false};
    std::atomic<bool> reconnect_{false};
    std::atomic<bool> deviceGone_{false};

    libusb_transfer* transfers_[kReadsInFlight] = {};
    uint8_t* buffers_[kReadsInFlight] = {};
    int readsInFlight_ = 0;
    bool readsSubmitted_ = false;

    bool haveHelloAck_ = false;
    bool streaming_ = false;
    int width_ = 0;
    int height_ = 0;
    int announcedFps_ = 0;
    int announcedBitrate_ = 0;
    // CONFIG of the decoder that is open now, so an identical repeat does not reopen it.
    std::string openCsd_;
    QString deviceName_;
    QString deviceLabel_;
    QString status_ = "Starting";
    QString lastError_;

    bool offsetValid_ = false;
    qint64 offsetUs_ = 0;
    qint64 bestRttUs_ = 0;

    qint64 lastHelloAt_ = 0;
    qint64 lastPingAt_ = 0;
    qint64 lastKeyframeAt_ = 0;
    qint64 lastFrameAt_ = 0;
    qint64 lastStatsAt_ = 0;
    qint64 lastBytes_ = 0;
    qint64 bytesTotal_ = 0;
    qint64 decodedFrames_ = 0;
    qint64 framesInWindow_ = 0;
    qint64 lastSwitchAttempt_ = 0;

    double fps_ = 0.0;
    double mbit_ = 0.0;
    double latencyMs_ = 0.0;
    int dropped_ = 0;
    int crcErrors_ = 0;

    // Numbers reported by the phone.
    qint64 phoneFramesSent_ = 0;
    qint64 phoneFramesDropped_ = 0;
    qint64 phoneKbps_ = 0;
    qint64 phoneEncodeUs_ = 0;
    qint64 phoneQueue_ = 0;
    qint64 phoneWriteUs_ = 0;
};

// --------------------------------------------------------------------------- helpers

void Worker::setStatus(const QString& status) {
    if (status_ == status) return;
    status_ = status;
    publishStats(monoUs());
}

void Worker::fail(const QString& message) {
    lastError_ = message;
    status_ = message;
    publishStats(monoUs());
}

void Worker::sleepInterruptible(int milliseconds) {
    const int step = 50;
    int slept = 0;
    while (!stop_ && slept < milliseconds) {
        std::this_thread::sleep_for(std::chrono::milliseconds(step));
        slept += step;
    }
}

std::shared_ptr<QImage> Worker::acquireImage() {
    auto pool = pool_;
    std::lock_guard<std::mutex> lock(pool->mutex);
    if (pool->entries.empty()) {
        for (int i = 0; i < 4; ++i) {
            FramePool::Slot slot;
            slot.image = std::make_shared<QImage>();
            pool->entries.push_back(slot);
        }
    }
    for (size_t i = 0; i < pool->entries.size(); ++i) {
        if (!pool->entries[i].busy) {
            pool->entries[i].busy = true;
            QImage* raw = pool->entries[i].image.get();
            return std::shared_ptr<QImage>(raw, [pool, i](QImage*) {
                std::lock_guard<std::mutex> lock(pool->mutex);
                pool->entries[i].busy = false;
            });
        }
    }
    return nullptr;
}

// ------------------------------------------------------------------------- statistics

void Worker::publishStats(qint64 now) {
    if (lastStatsAt_ != 0 && now > lastStatsAt_) {
        const double seconds = static_cast<double>(now - lastStatsAt_) / 1e6;
        if (seconds > 0.05) {
            fps_ = static_cast<double>(framesInWindow_) / seconds;
            mbit_ = static_cast<double>(bytesTotal_ - lastBytes_) * 8.0 / seconds / 1e6;
            framesInWindow_ = 0;
            lastBytes_ = bytesTotal_;
            lastStatsAt_ = now;
        }
    } else {
        lastStatsAt_ = now;
    }

    SessionStats out;
    out.status = status_;
    out.device = deviceLabel_.isEmpty() ? QStringLiteral("not connected") : deviceLabel_;
    out.resolution = (width_ > 0 && height_ > 0)
                         ? QStringLiteral("%1 × %2").arg(width_).arg(height_)
                         : QStringLiteral("—");
    out.usbSpeed = QString::fromStdString(usb_.speedLabel());
    out.error = lastError_;
    out.fps = fps_;
    out.mbit = mbit_;
    out.latencyMs = latencyMs_;
    out.dropped = dropped_;
    out.frames = decodedFrames_;
    out.streaming = streaming_;
    out.width = streaming_ ? width_ : 0;
    out.height = streaming_ ? height_ : 0;
    emit stats(out);
}

// ---------------------------------------------------------------------------- libusb

void Worker::transferCallback(libusb_transfer* transfer) {
    auto* self = static_cast<Worker*>(transfer->user_data);
    if (self != nullptr) self->onTransfer(transfer);
}

void Worker::onTransfer(libusb_transfer* transfer) {
    const bool wasSubmitted = transfer->status != LIBUSB_TRANSFER_CANCELLED;
    if (transfer->status == LIBUSB_TRANSFER_COMPLETED && transfer->actual_length > 0) {
        bytesTotal_ += transfer->actual_length;
        const uint8_t* data = transfer->buffer;
        const int length = transfer->actual_length;
        parser_.feed(data, static_cast<size_t>(length),
                     [this](uint8_t type, const uint8_t* payload, uint32_t len) {
                         handleMessage(type, payload, len);
                     });
    } else if (transfer->status == LIBUSB_TRANSFER_NO_DEVICE) {
        deviceGone_ = true;
    } else if (transfer->status != LIBUSB_TRANSFER_COMPLETED &&
               transfer->status != LIBUSB_TRANSFER_CANCELLED) {
        qWarning() << "USB read error:" << libusb_error_name(transfer->status);
    }

    if (stop_ || deviceGone_ || reconnect_ || !wasSubmitted) {
        if (readsInFlight_ > 0) --readsInFlight_;
        return;
    }
    if (libusb_submit_transfer(transfer) != 0) {
        if (readsInFlight_ > 0) --readsInFlight_;
    }
}

void Worker::submitReads() {
    if (readsSubmitted_) return;
    readsSubmitted_ = true;
    readsInFlight_ = 0;
    for (int i = 0; i < kReadsInFlight; ++i) {
        if (buffers_[i] == nullptr) {
            buffers_[i] = new (std::nothrow) uint8_t[kReadSize];
        }
        if (buffers_[i] == nullptr) continue;
        libusb_transfer* transfer = libusb_alloc_transfer(0);
        if (transfer == nullptr) continue;
        libusb_fill_bulk_transfer(transfer, usb_.handle(), usb_.endpointIn(), buffers_[i],
                                  kReadSize, &Worker::transferCallback, this, 0);
        transfers_[i] = transfer;
        if (libusb_submit_transfer(transfer) == 0) {
            ++readsInFlight_;
        }
    }
}

void Worker::cancelReads() {
    if (!readsSubmitted_ || usb_.context() == nullptr) return;
    for (auto* transfer : transfers_) {
        if (transfer != nullptr) libusb_cancel_transfer(transfer);
    }

    auto pump = [this](qint64 deadline) {
        while (readsInFlight_ > 0 && monoUs() < deadline) {
            timeval tv{0, 20 * 1000};
            libusb_handle_events_timeout_completed(usb_.context(), &tv, nullptr);
        }
    };
    pump(monoUs() + 3'000'000);

    if (readsInFlight_ > 0 && usb_.isOpen()) {
        // libusb_close() cancels whatever is left; the callbacks then report NO_DEVICE.
        usb_.closeDevice();
        pump(monoUs() + 2'000'000);
    }

    if (readsInFlight_ == 0) {
        for (int i = 0; i < kReadsInFlight; ++i) {
            if (transfers_[i] != nullptr) {
                libusb_free_transfer(transfers_[i]);
                transfers_[i] = nullptr;
            }
            delete[] buffers_[i];
            buffers_[i] = nullptr;
        }
    } else {
        // libusb still owns these transfers, so freeing them or their buffers would be a
        // use-after-free. Leak both and forget them; the OS reclaims them at exit.
        qWarning() << "Backstop: leaking" << readsInFlight_ << "in-flight USB transfers";
        for (int i = 0; i < kReadsInFlight; ++i) {
            transfers_[i] = nullptr;
            buffers_[i] = nullptr;
        }
    }
    readsInFlight_ = 0;
    readsSubmitted_ = false;
}

// ------------------------------------------------------------------------- protocol

bool Worker::writeMessage(uint8_t type, const std::vector<uint8_t>& payload) {
    if (!usb_.isOpen()) return false;
    const std::vector<uint8_t> bytes = buildMessage(type, payload, static_cast<uint64_t>(monoUs()));
    int transferred = 0;
    const int rc = libusb_bulk_transfer(usb_.handle(), usb_.endpointOut(),
                                        const_cast<unsigned char*>(bytes.data()),
                                        static_cast<int>(bytes.size()), &transferred, 200);
    if (rc == LIBUSB_ERROR_NO_DEVICE) deviceGone_ = true;
    return rc == 0 && transferred == static_cast<int>(bytes.size());
}

void Worker::sendHello() {
    lastHelloAt_ = monoUs();
    std::vector<uint8_t> payload;
    putU16(payload, kVersion);
    putU16(payload, static_cast<uint16_t>(kMaxPayload / 1024));
    putU32(payload, 0);
    const char* name = "Backstop Desktop";
    for (size_t i = 0; i < 32; ++i) {
        payload.push_back(i < std::strlen(name) ? static_cast<uint8_t>(name[i]) : 0);
    }
    writeMessage(kHello, payload);
}

void Worker::sendPing() {
    lastPingAt_ = monoUs();
    std::vector<uint8_t> payload;
    putU64(payload, static_cast<uint64_t>(monoUs()));
    writeMessage(kPing, payload);
}

void Worker::requestKeyframe() {
    lastKeyframeAt_ = monoUs();
    writeMessage(kKeyframeRequest, {});
}

void Worker::handleMessage(uint8_t type, const uint8_t* payload, uint32_t length) {
    switch (type) {
        case kHelloAck:
            handleHelloAck(payload, length);
            break;
        case kConfig:
            handleConfig(payload, length);
            break;
        case kVideo:
            handleVideo(payload, length);
            break;
        case kStats:
            if (length >= 24) {
                phoneFramesSent_ = readU32(payload);
                phoneFramesDropped_ = readU32(payload + 4);
                phoneKbps_ = readU32(payload + 8);
                phoneEncodeUs_ = readU32(payload + 12);
                phoneQueue_ = readU32(payload + 16);
                phoneWriteUs_ = readU32(payload + 20);
            }
            break;
        case kStop:
            streaming_ = false;
            decoder_.close();
            setStatus("The phone stopped casting");
            break;
        case kPong:
            handlePong(payload, length);
            break;
        default:
            break;
    }
}

void Worker::handleHelloAck(const uint8_t* payload, uint32_t length) {
    if (length < 108) return;
    const uint16_t version = readU16(payload);
    if (version != kVersion) {
        fail(QStringLiteral("Protocol version mismatch: phone %1, desktop %2")
                 .arg(version)
                 .arg(kVersion));
        deviceGone_ = true;
        return;
    }
    const int apiLevel = payload[2];
    const int displayWidth = static_cast<int>(readU32(payload + 4));
    const int displayHeight = static_cast<int>(readU32(payload + 8));
    const char* nameStart = reinterpret_cast<const char*>(payload + 12);
    deviceName_ =
        QString::fromUtf8(nameStart, static_cast<int>(boundedTextLength(nameStart, 64)));
    const char* versionStart = reinterpret_cast<const char*>(payload + 76);
    const QString appVersion =
        QString::fromUtf8(versionStart, static_cast<int>(boundedTextLength(versionStart, 32)));
    haveHelloAck_ = true;
    lastError_.clear();
    deviceLabel_ = QStringLiteral("%1 · Android API %2 · display %3×%4 · app %5")
                       .arg(deviceName_.isEmpty() ? QStringLiteral("Pixel 8") : deviceName_)
                       .arg(apiLevel)
                       .arg(displayWidth)
                       .arg(displayHeight)
                       .arg(appVersion);
    setStatus(QStringLiteral("Connected to %1").arg(deviceLabel_));
    sendPing();
}

void Worker::handleConfig(const uint8_t* payload, uint32_t length) {
    if (length < 20) return;
    const int width = static_cast<int>(readU32(payload));
    const int height = static_cast<int>(readU32(payload + 4));
    if (width <= 0 || height <= 0) return;
    const int fps = static_cast<int>(readU32(payload + 8));
    const int bitrate = static_cast<int>(readU32(payload + 12));
    const uint32_t csdSize = readU32(payload + 16);
    if (csdSize > length - 20) return;

    const uint8_t* csd = csdSize > 0 ? payload + 20 : nullptr;
    const bool sameCsd =
        openCsd_.size() == csdSize && (csd == nullptr || std::memcmp(openCsd_.data(), csd, csdSize) == 0);
    const bool sameShape = decoder_.isOpen() && width == width_ && height == height_;

    // The new geometry is valid from here on, whether or not the decoder can use the CSD.
    // A frame of the old shape that arrives later must be dropped, not decoded.
    width_ = width;
    height_ = height;
    announcedFps_ = fps;
    announcedBitrate_ = bitrate;
    streaming_ = true;
    lastFrameAt_ = monoUs();

    // The phone repeats SPS/PPS with every keyframe, so an unchanged CONFIG keeps the
    // decoder that is already open. A new shape or new SPS/PPS reopens it.
    if (!(sameCsd && sameShape)) {
        std::string error;
        bool opened = decoder_.open(csd, csdSize, error);
        if (!opened) {
            // A CSD the decoder rejects must not freeze the picture. The encoder repeats
            // SPS/PPS in front of every keyframe, so FFmpeg can configure itself from the
            // stream; handleVideo opens the decoder that way on the next frame of this shape.
            std::string retryError;
            opened = decoder_.open(nullptr, 0, retryError);
            if (!opened) error += "; " + retryError;
        }
        if (opened) {
            lastError_.clear();
            if (csd != nullptr && csdSize > 0) {
                openCsd_.assign(reinterpret_cast<const char*>(csd), csdSize);
            } else {
                openCsd_.clear();
            }
        } else {
            // Keep the session alive. The decoder is retried when frames arrive.
            openCsd_.clear();
            lastError_ = QStringLiteral("Decoder failed: %1").arg(QString::fromStdString(error));
            requestKeyframe();
        }
    } else {
        lastError_.clear();
    }

    // A CONFIG also arrives when the phone rotates, so this reports the new shape.
    setStatus(QStringLiteral("Streaming %1×%2 @ %3 fps, %4 Mbit/s")
                  .arg(width)
                  .arg(height)
                  .arg(fps)
                  .arg(bitrate / 1000000));
    publishStats(monoUs());
}

void Worker::handleVideo(const uint8_t* payload, uint32_t length) {
    if (length < kVideoHeaderSize) {
        ++dropped_;
        return;
    }
    const VideoHeader header = parseVideoHeader(payload);
    const uint32_t dataLength = length - kVideoHeaderSize;
    if (header.dataLen != dataLength) {
        ++dropped_;
        return;
    }
    if (header.width != width_ || header.height != height_) {
        // A frame from before a rotation: the next CONFIG and keyframe describe the new
        // picture. Dropping it keeps the old shape from reaching the new decoder.
        ++dropped_;
        if (monoUs() - lastKeyframeAt_ > 300 * 1000) requestKeyframe();
        return;
    }
    if (crc32(payload + kVideoHeaderSize, dataLength) != header.crc) {
        ++dropped_;
        ++crcErrors_;
        if (monoUs() - lastKeyframeAt_ > 300 * 1000) requestKeyframe();
        return;
    }
    if (!decoder_.isOpen()) {
        // The last CONFIG did not give the decoder a usable CSD. Every keyframe repeats
        // SPS/PPS, so FFmpeg can configure itself from the stream. This keeps a rotation
        // from leaving the picture frozen.
        std::string openError;
        if (!decoder_.open(nullptr, 0, openError)) {
            ++dropped_;
            if (monoUs() - lastKeyframeAt_ > 300 * 1000) requestKeyframe();
            return;
        }
        openCsd_.clear();
    }

    auto image = acquireImage();
    if (!image) {
        ++dropped_;
        return;
    }

    int64_t pts = static_cast<int64_t>(header.captureTsUs);
    std::string error;
    if (decoder_.decode(payload + kVideoHeaderSize, dataLength,
                        static_cast<int64_t>(header.captureTsUs), &pts, *image, error)) {
        if (offsetValid_) {
            const double latency =
                static_cast<double>(monoUs() + offsetUs_ - static_cast<qint64>(header.captureTsUs)) / 1000.0;
            if (latency >= 0.0 && latency < 5000.0) {
                latencyMs_ = latencyMs_ == 0.0 ? latency : latencyMs_ * 0.85 + latency * 0.15;
            }
        }
        FrameRef ref;
        ref.image = image;
        ref.ptsUs = pts;
        ref.seq = header.seq;
        emit frame(ref);
        ++decodedFrames_;
        ++framesInWindow_;
        lastFrameAt_ = monoUs();
        if (!lastError_.isEmpty()) lastError_.clear();
    } else {
        if (!error.empty()) {
            lastError_ = QStringLiteral("Decode: %1").arg(QString::fromStdString(error));
            ++dropped_;
        }
        // No picture yet: the decoder needs the SPS/PPS keyframe that follows.
    }
}

void Worker::handlePong(const uint8_t* payload, uint32_t length) {
    if (length < 16) return;
    const qint64 echo = static_cast<qint64>(readU64(payload));
    const qint64 phoneTs = static_cast<qint64>(readU64(payload + 8));
    const qint64 now = monoUs();
    const qint64 rtt = now - echo;
    if (rtt < 0 || rtt > 500 * 1000) return;
    const qint64 sample = phoneTs - (echo + rtt / 2);
    if (!offsetValid_ || rtt <= bestRttUs_) {
        offsetUs_ = sample;
        bestRttUs_ = rtt;
        offsetValid_ = true;
    }
}

// ---------------------------------------------------------------------------- loops

void Worker::streamLoop() {
    submitReads();
    haveHelloAck_ = false;
    streaming_ = false;
    offsetValid_ = false;
    lastHelloAt_ = 0;
    lastPingAt_ = 0;
    lastKeyframeAt_ = 0;
    lastFrameAt_ = monoUs();
    sendHello();

    while (!stop_ && !deviceGone_ && !reconnect_ && usb_.isOpen()) {
        timeval tv{0, 20 * 1000};
        libusb_handle_events_timeout_completed(usb_.context(), &tv, nullptr);

        const qint64 now = monoUs();
        if (!haveHelloAck_ && now - lastHelloAt_ > kHelloRetryUs) sendHello();
        if (haveHelloAck_ && now - lastPingAt_ > kPingIntervalUs) sendPing();
        if (streaming_ && now - lastFrameAt_ > kStallUs && now - lastKeyframeAt_ > kKeyframeRetryUs) {
            requestKeyframe();
        }
        if (now - lastStatsAt_ > kStatsIntervalUs) publishStats(now);
    }

    cancelReads();
    usb_.closeDevice();
    decoder_.close();
    parser_.reset();
    streaming_ = false;
    haveHelloAck_ = false;
    deviceGone_ = false;
    reconnect_ = false;
    setStatus("USB link closed, waiting for the phone");
    publishStats(monoUs());
}

void Worker::run() {
    std::string error;
    if (!usb_.init(error)) {
        fail(QStringLiteral("USB init failed: %1").arg(QString::fromStdString(error)));
        return;
    }

    setStatus("Looking for the phone");
    publishStats(monoUs());

    while (!stop_) {
        if (reconnect_.exchange(false)) {
            usb_.closeDevice();
            decoder_.close();
            parser_.reset();
            haveHelloAck_ = false;
            streaming_ = false;
            offsetValid_ = false;
            setStatus("Reconnecting");
        }

        if (usb_.isOpen()) {
            streamLoop();
            continue;
        }

        std::string info;
        if (usb_.openAccessory(error, info) == 0) {
            deviceLabel_ = QString::fromStdString(info);
            lastHelloAt_ = 0;
            setStatus("Accessory open, starting the session");
            publishStats(monoUs());
            continue;
        }

        const qint64 now = monoUs();
        if (now - lastSwitchAttempt_ > 5 * 1000 * 1000) {
            lastSwitchAttempt_ = now;
            std::string switchError;
            if (usb_.switchPhoneToAccessory(switchError) == 0) {
                lastError_.clear();
                setStatus("Switching the phone to AOA accessory mode");
                publishStats(monoUs());
                sleepInterruptible(900);
                continue;
            }
            const QString text = QString::fromStdString(switchError);
            if (text.contains(QStringLiteral("cannot open")) ||
                text.contains(QStringLiteral("GET_PROTOCOL")) ||
                text.contains(QStringLiteral("ACCESSORY_START"))) {
                lastError_ = text;
            }
        }

        setStatus(usb_.context() != nullptr ? "Waiting for the phone over USB"
                                            : "USB unavailable");
        publishStats(monoUs());
        sleepInterruptible(400);
    }

    cancelReads();
    usb_.closeDevice();
    usb_.shutdown();
    qInfo() << "Backstop AOA Screencast USB worker stopped";
}

// -------------------------------------------------------------------------- session

CastSession::CastSession(QObject* parent) : QObject(parent) {
    worker_ = new Worker();
    worker_->moveToThread(&thread_);
    connect(&thread_, &QThread::started, worker_, &Worker::run);
    connect(worker_, &Worker::frame, this, &CastSession::frameReady, Qt::QueuedConnection);
    connect(worker_, &Worker::stats, this, &CastSession::statsChanged, Qt::QueuedConnection);
    thread_.setObjectName(QStringLiteral("backstop-usb"));
}

CastSession::~CastSession() { shutdown(); }

void CastSession::start() {
    if (!thread_.isRunning()) thread_.start();
}

void CastSession::shutdown() {
    if (worker_ != nullptr) {
        worker_->requestStop();
        thread_.quit();
        if (thread_.wait(10000)) {
            delete worker_;
        } else {
            // Never delete a QObject that a running thread still uses.
            qWarning() << "Backstop: USB worker did not stop; leaving it to process exit";
        }
        worker_ = nullptr;
    }
}

void CastSession::requestReconnect() {
    if (worker_ != nullptr) worker_->requestReconnect();
}

}  // namespace pc

#include "CastSession.moc"
