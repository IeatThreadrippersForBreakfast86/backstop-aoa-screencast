#pragma once

#include <QImage>
#include <QObject>
#include <QString>
#include <QThread>

#include <memory>

namespace pc {

/** One decoded picture plus its capture timestamp. */
struct FrameRef {
    std::shared_ptr<QImage> image;
    qint64 ptsUs = 0;
    quint32 seq = 0;
};

struct SessionStats {
    QString status;
    QString device;
    QString resolution;
    QString usbSpeed;
    QString error;
    double fps = 0.0;
    double mbit = 0.0;
    double latencyMs = 0.0;
    int dropped = 0;
    qint64 frames = 0;
    bool streaming = false;
    // Size of the coded frame. It changes when the phone rotates.
    int width = 0;
    int height = 0;
};

class Worker;

/**
 * Owns the USB worker thread. The desktop side switches the phone into accessory mode,
 * opens the accessory, negotiates the protocol, decodes H.264 and publishes frames.
 */
class CastSession : public QObject {
    Q_OBJECT
public:
    explicit CastSession(QObject* parent = nullptr);
    ~CastSession() override;

    void start();
    void shutdown();
    void requestReconnect();

signals:
    void frameReady(pc::FrameRef frame);
    void statsChanged(pc::SessionStats stats);

private:
    QThread thread_;
    Worker* worker_ = nullptr;
};

}  // namespace pc

Q_DECLARE_METATYPE(pc::FrameRef)
Q_DECLARE_METATYPE(pc::SessionStats)
