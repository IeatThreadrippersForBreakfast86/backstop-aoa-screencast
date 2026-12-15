#include "MainWindow.h"

#include "VideoWidget.h"

#include <QCloseEvent>
#include <QGridLayout>
#include <QGuiApplication>
#include <QHBoxLayout>
#include <QKeyEvent>
#include <QLabel>
#include <QPushButton>
#include <QScreen>
#include <QShowEvent>
#include <QStyle>
#include <QTimer>
#include <QVBoxLayout>

namespace {

/** Height of everything except the video, used until the layout can be measured. */
constexpr int kFallbackChromeHeight = 130;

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
}

MainWindow::~MainWindow() = default;

void MainWindow::buildUi() {
    setWindowTitle(QStringLiteral("PixelCast"));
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
    auto* title = new QLabel(QStringLiteral("PixelCast"), topBar_);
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
    if (placed_) return;
    placed_ = true;
    // After the first layout pass, so the measured chrome is right.
    QTimer::singleShot(0, this, [this]() {
        const int width = streamWidth_ > 0 ? streamWidth_ : 1080;
        const int height = streamHeight_ > 0 ? streamHeight_ : 2400;
        fitWindowToStream(width, height);
    });
}

void MainWindow::fitWindowToStream(int streamWidth, int streamHeight) {
    if (streamWidth <= 0 || streamHeight <= 0) return;
    if (isFullScreen() || isMaximized()) return;

    const double aspect = static_cast<double>(streamWidth) / static_cast<double>(streamHeight);
    if (aspect < 0.2 || aspect > 5.0) return;

    const QScreen* screen = this->screen() != nullptr ? this->screen()
                                                      : QGuiApplication::primaryScreen();
    const QRect available = screen != nullptr ? screen->availableGeometry()
                                              : QRect(0, 0, 1920, 1080);
    if (available.width() < 240 || available.height() < 240) return;

    // The window is the video area plus the bars above and below it.
    int chromeWidth = 0;
    int chromeHeight = kFallbackChromeHeight;
    if (isVisible() && video_->width() > 0 && video_->height() > 0 &&
        video_->width() <= width() && video_->height() <= height()) {
        chromeWidth = width() - video_->width();
        chromeHeight = height() - video_->height();
    }

    const int margin = 6;
    const int maxVideoWidth = available.width() - chromeWidth - 2 * margin;
    const int maxVideoHeight = available.height() - chromeHeight - 2 * margin;
    if (maxVideoWidth < 120 || maxVideoHeight < 120) return;

    int videoHeight = maxVideoHeight;
    int videoWidth = qRound(videoHeight * aspect);
    if (videoWidth > maxVideoWidth) {
        videoWidth = maxVideoWidth;
        videoHeight = qRound(videoWidth / aspect);
    }

    int windowWidth = qMax(minimumWidth(), videoWidth + chromeWidth);
    int windowHeight = qMax(minimumHeight(), videoHeight + chromeHeight);
    windowWidth = qMin(windowWidth, available.width());
    windowHeight = qMin(windowHeight, available.height());

    resize(windowWidth, windowHeight);
    move(available.x() + (available.width() - windowWidth) / 2,
         available.y() + (available.height() - windowHeight) / 2);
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
    if (session_ != nullptr) session_->shutdown();
    QMainWindow::closeEvent(event);
}
