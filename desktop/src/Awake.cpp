#include "Awake.h"

#include <QProcess>
#include <QStandardPaths>

#ifdef _WIN32
#include <windows.h>
#endif
#if defined(BACKSTOP_HAVE_DBUS) && !defined(_WIN32)
#include <QDBusConnection>
#include <QDBusMessage>
#include <QVariant>
#endif

namespace {

constexpr int kPokeIntervalMs = 25000;

QString appName() { return QStringLiteral("Backstop AOA Screencast"); }
QString appReason() { return QStringLiteral("Backstop AOA Screencast shows the phone screen over USB"); }

}  // namespace

Awake::Awake(QObject* parent) : QObject(parent) {
#ifndef _WIN32
    pokeTimer_.setInterval(kPokeIntervalMs);
    connect(&pokeTimer_, &QTimer::timeout, this, &Awake::pokeXScreenSaver);
#endif
}

Awake::~Awake() { stop(); }

void Awake::start() {
    if (active_) return;
    active_ = true;
#ifdef _WIN32
    // No window, process or session object is needed: the state stays until stop().
    SetThreadExecutionState(ES_CONTINUOUS | ES_DISPLAY_REQUIRED | ES_SYSTEM_REQUIRED);
#else
    inhibitScreenSaver();
    startLogindLock();
    pokeXScreenSaver();
    pokeTimer_.start();
#endif
}

void Awake::stop() {
    if (!active_) return;
    active_ = false;
#ifdef _WIN32
    SetThreadExecutionState(ES_CONTINUOUS);
#else
    pokeTimer_.stop();

    if (xscreensaver_ != nullptr && xscreensaver_->state() != QProcess::NotRunning) {
        xscreensaver_->kill();
        xscreensaver_->waitForFinished(200);
    }
    releaseScreenSaver();
    stopLogindLock();
#endif
}

void Awake::inhibitScreenSaver() {
#ifdef BACKSTOP_HAVE_DBUS
    if (screenSaverHeld_) return;
    QDBusConnection bus = QDBusConnection::sessionBus();
    if (!bus.isConnected()) return;

    QDBusMessage call = QDBusMessage::createMethodCall(
        QStringLiteral("org.freedesktop.ScreenSaver"),
        QStringLiteral("/org/freedesktop/ScreenSaver"),
        QStringLiteral("org.freedesktop.ScreenSaver"),
        QStringLiteral("Inhibit"));
    call << appName() << appReason();
    const QDBusMessage reply = bus.call(call, QDBus::Block, 1500);
    if (reply.type() != QDBusMessage::ReplyMessage || reply.arguments().isEmpty()) return;

    const unsigned int cookie = reply.arguments().constFirst().toUInt();
    if (cookie == 0) return;
    inhibitCookie_ = cookie;
    screenSaverHeld_ = true;
#endif
}

void Awake::releaseScreenSaver() {
#ifdef BACKSTOP_HAVE_DBUS
    if (!screenSaverHeld_) return;
    screenSaverHeld_ = false;
    const unsigned int cookie = inhibitCookie_;
    inhibitCookie_ = 0;

    QDBusConnection bus = QDBusConnection::sessionBus();
    if (!bus.isConnected()) return;

    QDBusMessage call = QDBusMessage::createMethodCall(
        QStringLiteral("org.freedesktop.ScreenSaver"),
        QStringLiteral("/org/freedesktop/ScreenSaver"),
        QStringLiteral("org.freedesktop.ScreenSaver"),
        QStringLiteral("UnInhibit"));
    call << cookie;
    bus.call(call, QDBus::Block, 1500);
#endif
}

void Awake::startLogindLock() {
    if (logind_ != nullptr) return;
    if (QStandardPaths::findExecutable(QStringLiteral("systemd-inhibit")).isEmpty()) return;

    logind_ = new QProcess(this);
    logind_->setStandardOutputFile(QProcess::nullDevice());
    logind_->setStandardErrorFile(QProcess::nullDevice());
    // The lock is held while systemd-inhibit runs, so the child stays alive.
    logind_->start(QStringLiteral("systemd-inhibit"),
                   {QStringLiteral("--what=idle"), QStringLiteral("--who=") + appName(),
                    QStringLiteral("--why=") + appReason(), QStringLiteral("--mode=block"),
                    QStringLiteral("sleep"), QStringLiteral("infinity")});
}

void Awake::stopLogindLock() {
    if (logind_ == nullptr) return;
    QProcess* process = logind_;
    logind_ = nullptr;
    if (process->state() != QProcess::NotRunning) {
        process->terminate();
        if (!process->waitForFinished(500)) {
            process->kill();
            process->waitForFinished(500);
        }
    }
    delete process;
}

void Awake::pokeXScreenSaver() {
    if (QStandardPaths::findExecutable(QStringLiteral("xscreensaver-command")).isEmpty()) return;
    if (xscreensaver_ == nullptr) {
        xscreensaver_ = new QProcess(this);
        xscreensaver_->setStandardOutputFile(QProcess::nullDevice());
        xscreensaver_->setStandardErrorFile(QProcess::nullDevice());
    }
    if (xscreensaver_->state() != QProcess::NotRunning) return;
    // Resets the idle timer of xscreensaver and un-blanks the screen.
    xscreensaver_->start(QStringLiteral("xscreensaver-command"), {QStringLiteral("--deactivate")});
}
