#pragma once

#include <QWidget>

#include "CastSession.h"

class VideoWidget : public QWidget {
    Q_OBJECT
public:
    explicit VideoWidget(QWidget* parent = nullptr);

    void setFrame(const pc::FrameRef& frame);
    void setMessage(const QString& message);

protected:
    void paintEvent(QPaintEvent* event) override;

private:
    pc::FrameRef frame_;
    QString message_;
};
