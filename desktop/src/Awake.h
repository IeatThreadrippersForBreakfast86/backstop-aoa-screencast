#pragma once

#include <QObject>
#include <QTimer>

class QProcess;

/**
 * Keeps the laptop awake while the viewer is open.
 *
 * It asks the desktop to stop the screensaver and the idle blanking:
 *  - the freedesktop ScreenSaver D-Bus interface (Lubuntu's xscreensaver
 *    honours it through xscreensaver-systemd; no extra packages are needed),
 *  - a systemd-logind idle lock through systemd-inhibit, which stops automatic
 *    suspend on idle where the session honours it,
 *  - xscreensaver-command --deactivate every 25 s, a fallback for desktops
 *    where the D-Bus name is not present.
 *
 * All three are optional. A missing service or program is ignored.
 */
class Awake : public QObject {
    Q_OBJECT
public:
    explicit Awake(QObject* parent = nullptr);
    ~Awake() override;

    /** Starts keeping the screen awake. Does nothing if it is already active. */
    void start();
    /** Releases every lock that start() took. */
    void stop();
    bool isActive() const { return active_; }

private:
    void inhibitScreenSaver();
    void releaseScreenSaver();
    void startLogindLock();
    void stopLogindLock();
    void pokeXScreenSaver();

    bool active_ = false;
    bool screenSaverHeld_ = false;
    unsigned int inhibitCookie_ = 0;
    QProcess* logind_ = nullptr;
    QProcess* xscreensaver_ = nullptr;
    QTimer pokeTimer_;
};
