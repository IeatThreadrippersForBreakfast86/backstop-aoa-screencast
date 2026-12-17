#include "MainWindow.h"

#include "Awake.h"
#include "VideoWidget.h"

#include <QCloseEvent>
#include <QCoreApplication>
#include <QGridLayout>
#include <QGuiApplication>
#include <QHBoxLayout>
#include <QKeyEvent>
#include <QLabel>
#include <QMargins>
#include <QPushButton>
#include <QScreen>
#include <QShowEvent>
#include <QStyle>
#include <QTimer>
#include <QVBoxLayout>
#include <QWindow>

namespace {

/** Height of everything except the video, used until the layout can be measured. */
constexpr int kFallbackChromeHeight = 130;

/** Free space left between the window frame and the usable screen edge. */
constexpr int kScreenMargin = 4;

QLabel* makeCaption(const QString& text, QWidget* parent) {
    auto* label = new QLabel(text, parent);
    label->setObjectName(QStringLiteral("caption"));
    return label;
}

QLabel* makeValue(const QString& text, QWidget* parent) {
    auto* label = new QLabel(text, parent);
    label->setObjectName(QStringLiteral("value"));
    label->setTextInteractionFlags(Qt::TextSelectableByMouse);
    return label;
}

}  // namespace

MainWindow::MainWindow(QWidget* parent) : QMainWindow(parent) {
    buildUi();

    session_ = new pc::CastSession(this);
    connect(session_, &pc::CastSession::frameReady, this, &MainWindow::onFrame,
            Qt::QueuedConnection);
    connect(session_, &pc::CastSession::statsChanged, this, &MainWindow::onStats,
            Qt::QueuedConnection);
    session_->start();

    // Stop Lubuntu's screensaver and idle blanking while the viewer is open.
    awake_ = new Awake(this);
}

MainWindow::~MainWindow() = default;

void MainWindow::buildUi() {
    setWindowTitle(QStringLiteral("Backstop AOA Screencast %1")
                       .arg(QCoreApplication::applicationVersion().isEmpty()
                                ? QStringLiteral("")
                                : QCoreApplication::applicationVersion())
                       .trimmed());
    // A small default that every screen can hold; showEvent() fits it to the screen.
    resize(420, 640);
    setMinimumSize(340, 360);

    setStyleSheet(QStringLiteral(R"(
        QMainWindow, QWidget#central { background: #0E1116; }
        QWidget#topbar { background: #121821; }
        QWidget#panel { background: #121821; }
        QLabel#title { color: #E6EDF3; font-size: 15px; font-weight: 600; }
        QLabel#chip { color: #0E1116; background: #4CC2FF; border-radius: 8px;
                      padding: 2px 9px; font-size: 10px; font-weight: 600; }
        QLabel#caption { color: #8B98A5; font-size: 10px; }
        QLabel#value { color: #E6EDF3; font-size: 12px; }
        QLabel#device { color: #8B98A5; font-size: 11px; }
        QLabel#message { color: #8B98A5; font-size: 11px; }
        QPushButton { color: #E6EDF3; background: #1D2632; border: 1px solid #2A3543;
                      border-radius: 6px; padding: 4px 10px; font-size: 11px; }
        QPushButton:hover { background: #243141; }
        QPushButton:pressed { background: #2B3A4C; }
        QPushButton#accent { color: #06121B; background: #4CC2FF; border: none; font-weight: 600; }
    )"));

    auto* central = new QWidget(this);
    central->setObjectName(QStringLiteral("central"));
    auto* root = new QVBoxLayout(central);
    root->setContentsMargins(0, 0, 0, 0);
    root->setSpacing(0);

    // One compact bar holds the title, the phone, the state and the two buttons, so the
    // video keeps the rest of the window.
    topBar_ = new QWidget(central);
    topBar_->setObjectName(QStringLiteral("topbar"));
    auto* topLayout = new QHBoxLayout(topBar_);
    topLayout->setContentsMargins(12, 6, 12, 6);
    topLayout->setSpacing(8);
    auto* title = new QLabel(QStringLiteral("Backstop"), topBar_);
    title->setObjectName(QStringLiteral("title"));
    topLayout->addWidget(title);

    deviceLabel_ = new QLabel(QStringLiteral("No device"), topBar_);
    deviceLabel_->setObjectName(QStringLiteral("device"));
    deviceLabel_->setMinimumWidth(0);
    deviceLabel_->setSizePolicy(QSizePolicy::Ignored, QSizePolicy::Preferred);
    deviceLabel_->setAlignment(Qt::AlignLeft | Qt::AlignVCenter);
    topLayout->addWidget(deviceLabel_, 1);

    statusChip_ = new QLabel(QStringLiteral("WAITING"), topBar_);
    statusChip_->setObjectName(QStringLiteral("chip"));
    topLayout->addWidget(statusChip_);

    auto* fullscreenButton = new QPushButton(QStringLiteral("Fullscreen (F11)"), topBar_);
    fullscreenButton->setObjectName(QStringLiteral("accent"));
    connect(fullscreenButton, &QPushButton::clicked, this, &MainWindow::toggleFullscreen);
    auto* reconnectButton = new QPushButton(QStringLiteral("Reconnect"), topBar_);
    connect(reconnectButton, &QPushButton::clicked, this, [this]() {
        messageLabel_->setText(QStringLiteral("Reconnecting the USB link…"));
        session_->requestReconnect();
    });
    topLayout->addWidget(fullscreenButton);
    topLayout->addWidget(reconnectButton);
    root->addWidget(topBar_);

    video_ = new VideoWidget(central);
    root->addWidget(video_, 1);

    panel_ = new QWidget(central);
    panel_->setObjectName(QStringLiteral("panel"));
    auto* panelLayout = new QVBoxLayout(panel_);
    panelLayout->setContentsMargins(12, 6, 12, 8);
    panelLayout->setSpacing(5);

    auto* grid = new QGridLayout();
    grid->setHorizontalSpacing(14);
    grid->setVerticalSpacing(1);
    resolutionLabel_ = makeValue(QStringLiteral("—"), panel_);
    fpsLabel_ = makeValue(QStringLiteral("—"), panel_);
    bitrateLabel_ = makeValue(QStringLiteral("—"), panel_);
    latencyLabel_ = makeValue(QStringLiteral("—"), panel_);
    usbLabel_ = makeValue(QStringLiteral("—"), panel_);
    framesLabel_ = makeValue(QStringLiteral("—"), panel_);

    grid->addWidget(makeCaption(QStringLiteral("RESOLUTION"), panel_), 0, 0);
    grid->addWidget(makeCaption(QStringLiteral("FRAME RATE"), panel_), 0, 1);
    grid->addWidget(makeCaption(QStringLiteral("USB BITRATE"), panel_), 0, 2);
    grid->addWidget(resolutionLabel_, 1, 0);
    grid->addWidget(fpsLabel_, 1, 1);
    grid->addWidget(bitrateLabel_, 1, 2);

    grid->addWidget(makeCaption(QStringLiteral("LATENCY"), panel_), 2, 0);
    grid->addWidget(makeCaption(QStringLiteral("USB LINK"), panel_), 2, 1);
    grid->addWidget(makeCaption(QStringLiteral("FRAMES"), panel_), 2, 2);
    grid->addWidget(latencyLabel_, 3, 0);
    grid->addWidget(usbLabel_, 3, 1);
    grid->addWidget(framesLabel_, 3, 2);
    for (int column = 0; column < 3; ++column) grid->setColumnStretch(column, 1);
    panelLayout->addLayout(grid);

    messageLabel_ = new QLabel(QStringLiteral("Starting the USB link"), panel_);
    messageLabel_->setObjectName(QStringLiteral("message"));
    messageLabel_->setWordWrap(true);
    messageLabel_->setMinimumWidth(0);
    messageLabel_->setSizePolicy(QSizePolicy::Ignored, QSizePolicy::Preferred);
    messageLabel_->setMaximumHeight(34);
    panelLayout->addWidget(messageLabel_);

    root->addWidget(panel_);
    setCentralWidget(central);
}

void MainWindow::onFrame(pc::FrameRef frame) {
    video_->setFrame(frame);
}

void MainWindow::showEvent(QShowEvent* event) {
    QMainWindow::showEvent(event);
    if (awake_ != nullptr) awake_->start();
    if (placed_) return;
    placed_ = true;
    // After the first layout pass, so the measured chrome is right.
    QTimer::singleShot(0, this, [this]() {
        const int width = streamWidth_ > 0 ? streamWidth_ : 1080;
        const int height = streamHeight_ > 0 ? streamHeight_ : 2400;
        fitWindowToStream(width, height);
    });
}

QRect MainWindow::usableScreen() const {
    const QScreen* screen = this->screen();
    if (screen == nullptr) {
        screen = QGuiApplication::screenAt(frameGeometry().center());
    }
    if (screen == nullptr) screen = QGuiApplication::primaryScreen();
    if (screen == nullptr) return QRect(0, 0, 1920, 1080);
    return screen->availableGeometry();
}

void MainWindow::fitWindowToStream(int streamWidth, int streamHeight) {
    if (streamWidth <= 0 || streamHeight <= 0) return;
    if (isFullScreen()) return;

    const double aspect = static_cast<double>(streamWidth) / static_cast<double>(streamHeight);
    if (aspect < 0.2 || aspect > 5.0) return;

    // A maximised window already covers the usable screen; the picture centres itself.
    if (isMaximized()) return;

    const QRect available = usableScreen();
    if (available.width() < 240 || available.height() < 240) return;

    // The window is the video area plus the bars above and below it.
    int chromeWidth = 0;
    int chromeHeight = kFallbackChromeHeight;
    if (isVisible() && video_->width() > 0 && video_->height() > 0 &&
        video_->width() <= width() && video_->height() <= height()) {
        chromeWidth = qMax(0, width() - video_->width());
        chromeHeight = qMax(0, height() - video_->height());
    }

    // The window frame (title bar, borders) is outside the client area and takes room
    // from the screen too, so the frame must fit, not only the client area.
    QMargins frame(0, 0, 0, 0);
    if (windowHandle() != nullptr) {
        const QMargins measured = windowHandle()->frameMargins();
        if (measured.left() >= 0 && measured.top() >= 0 && measured.right() >= 0 &&
            measured.bottom() >= 0) {
            frame = measured;
        }
    }
    const int frameWidth = frame.left() + frame.right();
    const int frameHeight = frame.top() + frame.bottom();

    const int maxVideoWidth = available.width() - chromeWidth - frameWidth - 2 * kScreenMargin;
    const int maxVideoHeight = available.height() - chromeHeight - frameHeight - 2 * kScreenMargin;
    if (maxVideoWidth < 120 || maxVideoHeight < 120) return;

    int videoHeight = maxVideoHeight;
    int videoWidth = qRound(videoHeight * aspect);
    if (videoWidth > maxVideoWidth) {
        videoWidth = maxVideoWidth;
        videoHeight = qRound(videoWidth / aspect);
    }

    const int maxWindowWidth = qMax(minimumWidth(), available.width() - frameWidth);
    const int maxWindowHeight = qMax(minimumHeight(), available.height() - frameHeight);
    int windowWidth = qMin(qMax(minimumWidth(), videoWidth + chromeWidth), maxWindowWidth);
    int windowHeight = qMin(qMax(minimumHeight(), videoHeight + chromeHeight), maxWindowHeight);

    // Centre the whole frame in the usable screen. move() and setGeometry() take the
    // frame position for a top-level window.
    const int frameX = available.x() + (available.width() - (windowWidth + frameWidth)) / 2;
    const int frameY = available.y() + (available.height() - (windowHeight + frameHeight)) / 2;

    // One request for position and size together: the window can never end up at the old
    // corner with the new size, which would push the picture off the screen.
    setGeometry(QRect(frameX, frameY, windowWidth, windowHeight));

    // A window manager may still adjust the frame after this call. Check the real frame
    // once the event loop and the window manager are done and pull it back inside.
    QTimer::singleShot(0, this, [this]() { keepFrameOnScreen(); });
    QTimer::singleShot(80, this, [this]() { keepFrameOnScreen(); });
}

void MainWindow::keepFrameOnScreen() {
    if (isFullScreen() || isMaximized()) return;
    const QRect available = usableScreen();
    const QRect frame = frameGeometry();
    if (frame.width() <= 0 || frame.height() <= 0) return;

    int x = frame.x();
    int y = frame.y();
    if (x + frame.width() > available.x() + available.width()) {
        x = available.x() + available.width() - frame.width();
    }
    if (y + frame.height() > available.y() + available.height()) {
        y = available.y() + available.height() - frame.height();
    }
    if (x < available.x()) x = available.x();
    if (y < available.y()) y = available.y();
    if (x == frame.x() && y == frame.y()) return;
    move(x, y);
}

void MainWindow::onStats(pc::SessionStats stats) {
    statusChip_->setText(stats.streaming ? QStringLiteral("LIVE") : QStringLiteral("WAITING"));
    statusChip_->setStyleSheet(stats.streaming
                                   ? QStringLiteral("background:#3FB950; color:#07130A;")
                                   : QString());
    statusChip_->setObjectName(QStringLiteral("chip"));
    statusChip_->style()->polish(statusChip_);

    deviceLabel_->setText(stats.device);
    deviceLabel_->setToolTip(stats.device);
    resolutionLabel_->setText(stats.resolution);
    fpsLabel_->setText(stats.streaming ? QStringLiteral("%1 fps").arg(stats.fps, 0, 'f', 1)
                                       : QStringLiteral("—"));
    bitrateLabel_->setText(stats.streaming ? QStringLiteral("%1 Mbit/s").arg(stats.mbit, 0, 'f', 1)
                                           : QStringLiteral("—"));
    latencyLabel_->setText(stats.streaming && stats.latencyMs > 0.0
                               ? QStringLiteral("%1 ms").arg(stats.latencyMs, 0, 'f', 0)
                               : QStringLiteral("—"));
    usbLabel_->setText(stats.usbSpeed);
    framesLabel_->setText(stats.streaming
                              ? QStringLiteral("%1 · %2 dropped").arg(stats.frames).arg(stats.dropped)
                              : QStringLiteral("—"));

    if (!stats.error.isEmpty()) {
        messageLabel_->setText(stats.error);
        messageLabel_->setToolTip(stats.error);
        messageLabel_->setStyleSheet(QStringLiteral("color:#F85149;"));
    } else {
        messageLabel_->setText(stats.status);
        messageLabel_->setToolTip(stats.status);
        messageLabel_->setStyleSheet(QString());
    }
    if (!stats.streaming) {
        video_->setMessage(stats.status);
    }

    // First frame, and again after every rotation of the phone.
    if (stats.streaming && stats.width > 0 && stats.height > 0 &&
        (stats.width != streamWidth_ || stats.height != streamHeight_)) {
        streamWidth_ = stats.width;
        streamHeight_ = stats.height;
        fitWindowToStream(stats.width, stats.height);
    }
}

void MainWindow::toggleFullscreen() { applyFullscreen(!isFullScreen()); }

void MainWindow::applyFullscreen(bool fullscreen) {
    if (fullscreen) {
        topBar_->hide();
        panel_->hide();
        showFullScreen();
    } else {
        topBar_->show();
        panel_->show();
        showNormal();
    }
}

void MainWindow::keyPressEvent(QKeyEvent* event) {
    if (event->key() == Qt::Key_F11 || event->key() == Qt::Key_F) {
        toggleFullscreen();
        return;
    }
    if (event->key() == Qt::Key_Escape && isFullScreen()) {
        applyFullscreen(false);
        return;
    }
    QMainWindow::keyPressEvent(event);
}

void MainWindow::closeEvent(QCloseEvent* event) {
    if (awake_ != nullptr) awake_->stop();
    if (session_ != nullptr) session_->shutdown();
    QMainWindow::closeEvent(event);
}
