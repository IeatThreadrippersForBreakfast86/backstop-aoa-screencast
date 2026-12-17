#pragma once

#include <QObject>
#include <QTimer>

class QProcess;

/**
 * Keeps the receiver screen awake while the viewer is open.
 *
 * Windows 10/11: SetThreadExecutionState(ES_DISPLAY_REQUIRED | ES_SYSTEM_REQUIRED).
 *   The state is released when the window closes.
 * Linux/BSD: asks the desktop to stop the screensaver and idle blanking:
 *  - the freedesktop ScreenSaver D-Bus interface (when Qt D-Bus is available),
 *  - a systemd-logind idle lock through systemd-inhibit, which stops automatic
 *    suspend on idle where the session honours it,
 *  - xscreensaver-command --deactivate every 25 s, a fallback for desktops
 *    where the D-Bus name is not present.
 *
 * Every mechanism is optional. A missing service or program is ignored.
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
