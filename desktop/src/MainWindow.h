#pragma once

#include <QMainWindow>
#include <QRect>

#include "CastSession.h"

class Awake;
class QLabel;
class QShowEvent;
class QWidget;
class VideoWidget;

class MainWindow : public QMainWindow {
    Q_OBJECT
public:
    explicit MainWindow(QWidget* parent = nullptr);
    ~MainWindow() override;

protected:
    void keyPressEvent(QKeyEvent* event) override;
    void closeEvent(QCloseEvent* event) override;
    void showEvent(QShowEvent* event) override;

private slots:
    void onFrame(pc::FrameRef frame);
    void onStats(pc::SessionStats stats);

private:
    void buildUi();
    void toggleFullscreen();
    void applyFullscreen(bool fullscreen);
    /**
     * Sizes the window so the whole window fits on the laptop screen and the video area
     * gets the most room the screen allows, at the shape of the stream. The window is
     * centred on the screen it is on.
     */
    void fitWindowToStream(int streamWidth, int streamHeight);
    /** Usable part of the screen the window is on (no taskbar). */
    QRect usableScreen() const;
    /** Moves the window back if its frame left the usable screen. */
    void keepFrameOnScreen();

    VideoWidget* video_ = nullptr;
    QWidget* topBar_ = nullptr;
    QWidget* panel_ = nullptr;
    QLabel* statusChip_ = nullptr;
    QLabel* deviceLabel_ = nullptr;
    QLabel* resolutionLabel_ = nullptr;
    QLabel* fpsLabel_ = nullptr;
    QLabel* bitrateLabel_ = nullptr;
    QLabel* latencyLabel_ = nullptr;
    QLabel* usbLabel_ = nullptr;
    QLabel* framesLabel_ = nullptr;
    QLabel* messageLabel_ = nullptr;
    pc::CastSession* session_ = nullptr;
    Awake* awake_ = nullptr;
    int streamWidth_ = 0;
    int streamHeight_ = 0;
    bool placed_ = false;
};
