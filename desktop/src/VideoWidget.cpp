#include "VideoWidget.h"

#include <QPainter>
#include <QPaintEvent>

VideoWidget::VideoWidget(QWidget* parent) : QWidget(parent) {
    setMinimumSize(320, 420);
    setSizePolicy(QSizePolicy::Expanding, QSizePolicy::Expanding);
    setAutoFillBackground(false);
    message_ = QStringLiteral("Connect the Pixel 8 with the USB cable");
}

void VideoWidget::setFrame(const pc::FrameRef& frame) {
    if (!frame.image || frame.image->isNull()) return;
    frame_ = frame;
    update();
}

void VideoWidget::setMessage(const QString& message) {
    message_ = message;
    update();
}

void VideoWidget::paintEvent(QPaintEvent* event) {
    Q_UNUSED(event);
    QPainter painter(this);
    painter.fillRect(rect(), QColor(6, 8, 11));

    if (frame_.image && !frame_.image->isNull()) {
        const QImage& image = *frame_.image;
        const QSize scaled = image.size().scaled(size(), Qt::KeepAspectRatio);
        const QRect target((width() - scaled.width()) / 2, (height() - scaled.height()) / 2,
                           scaled.width(), scaled.height());
        painter.setRenderHint(QPainter::SmoothPixmapTransform, true);
        painter.drawImage(target, image);
        return;
    }

    painter.setPen(QColor(139, 152, 165));
    QFont font = painter.font();
    font.setPointSize(13);
    painter.setFont(font);
    painter.drawText(rect().adjusted(24, 24, -24, -24), Qt::AlignCenter | Qt::TextWordWrap, message_);
}
