#pragma once

#include <QMainWindow>

#include "CastSession.h"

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
     * gets the most room the screen allows, at the shape of the stream.
     */
    void fitWindowToStream(int streamWidth, int streamHeight);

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
    int streamWidth_ = 0;
    int streamHeight_ = 0;
    bool placed_ = false;
};
