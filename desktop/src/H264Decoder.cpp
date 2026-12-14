#include "H264Decoder.h"

extern "C" {
#include <libavcodec/avcodec.h>
#include <libavutil/error.h>
#include <libavutil/imgutils.h>
#include <libavutil/opt.h>
#include <libswscale/swscale.h>
}

#include <cstring>

namespace pc {

H264Decoder::~H264Decoder() { close(); }

bool H264Decoder::open(const uint8_t* csd, size_t csdSize, std::string& error) {
    close();

    const AVCodec* codec = avcodec_find_decoder(AV_CODEC_ID_H264);
    if (codec == nullptr) {
        error = "FFmpeg has no H.264 decoder";
        return false;
    }
    context_ = avcodec_alloc_context3(codec);
    if (context_ == nullptr) {
        error = "cannot allocate the decoder";
        return false;
    }

    context_->flags |= AV_CODEC_FLAG_LOW_DELAY;
    context_->flags2 |= AV_CODEC_FLAG2_FAST;
    context_->thread_count = 2;
    context_->thread_type = FF_THREAD_SLICE;
    context_->pkt_timebase = AVRational{1, 1000000};

    if (csd != nullptr && csdSize > 0) {
        context_->extradata = static_cast<uint8_t*>(
            av_mallocz(csdSize + AV_INPUT_BUFFER_PADDING_SIZE));
        if (context_->extradata == nullptr) {
            error = "cannot allocate decoder extradata";
            close();
            return false;
        }
        std::memcpy(context_->extradata, csd, csdSize);
        context_->extradata_size = static_cast<int>(csdSize);
    }

    const int rc = avcodec_open2(context_, codec, nullptr);
    if (rc < 0) {
        char buffer[256];
        av_strerror(rc, buffer, sizeof(buffer));
        error = std::string("avcodec_open2 failed: ") + buffer;
        close();
        return false;
    }

    packet_ = av_packet_alloc();
    frame_ = av_frame_alloc();
    if (packet_ == nullptr || frame_ == nullptr) {
        error = "cannot allocate FFmpeg packet or frame";
        close();
        return false;
    }
    return true;
}

void H264Decoder::close() {
    if (sws_ != nullptr) {
        sws_freeContext(sws_);
        sws_ = nullptr;
    }
    swsWidth_ = 0;
    swsHeight_ = 0;
    if (frame_ != nullptr) {
        av_frame_free(&frame_);
    }
    if (packet_ != nullptr) {
        av_packet_free(&packet_);
    }
    if (context_ != nullptr) {
        avcodec_free_context(&context_);
    }
}

bool H264Decoder::decode(const uint8_t* data, size_t size, int64_t ptsUs, int64_t* outPtsUs,
                         QImage& image, std::string& error) {
    if (context_ == nullptr || packet_ == nullptr || frame_ == nullptr) {
        error = "decoder is not open";
        return false;
    }
    if (size == 0) return false;

    av_packet_unref(packet_);
    if (av_new_packet(packet_, static_cast<int>(size)) < 0) {
        error = "cannot allocate an input packet";
        return false;
    }
    std::memcpy(packet_->data, data, size);
    packet_->pts = ptsUs;
    packet_->dts = ptsUs;

    int rc = avcodec_send_packet(context_, packet_);
    av_packet_unref(packet_);

    if (rc < 0 && rc != AVERROR(EAGAIN)) {
        char buffer[256];
        av_strerror(rc, buffer, sizeof(buffer));
        error = std::string("avcodec_send_packet failed: ") + buffer;
        return false;
    }

    bool produced = false;
    while (true) {
        rc = avcodec_receive_frame(context_, frame_);
        if (rc == AVERROR(EAGAIN) || rc == AVERROR_EOF) break;
        if (rc < 0) {
            char buffer[256];
            av_strerror(rc, buffer, sizeof(buffer));
            error = std::string("avcodec_receive_frame failed: ") + buffer;
            break;
        }

        const int width = frame_->width;
        const int height = frame_->height;
        if (width <= 0 || height <= 0) continue;

        if (sws_ != nullptr && (swsWidth_ != width || swsHeight_ != height)) {
            sws_freeContext(sws_);
            sws_ = nullptr;
        }
        if (sws_ == nullptr) {
            sws_ = sws_getContext(width, height, static_cast<AVPixelFormat>(frame_->format), width,
                                  height, AV_PIX_FMT_BGRA, SWS_FAST_BILINEAR, nullptr, nullptr,
                                  nullptr);
            if (sws_ == nullptr) {
                error = "cannot create the colour conversion context";
                break;
            }
            swsWidth_ = width;
            swsHeight_ = height;
        }

        // MediaCodec encodes BT.709 limited range for HD output. Use the stream tags when
        // the encoder sent them, otherwise assume BT.709 limited.
        int matrix = SWS_CS_ITU709;
        switch (frame_->colorspace) {
            case AVCOL_SPC_BT470BG:
            case AVCOL_SPC_SMPTE170M:
                matrix = SWS_CS_ITU601;
                break;
            case AVCOL_SPC_BT709:
                matrix = SWS_CS_ITU709;
                break;
            default:
                matrix = SWS_CS_ITU709;
                break;
        }
        const int srcRange = (frame_->color_range == AVCOL_RANGE_JPEG) ? 1 : 0;
        sws_setColorspaceDetails(sws_, sws_getCoefficients(matrix), srcRange,
                                 sws_getCoefficients(SWS_CS_DEFAULT), 1, 0, 1 << 16, 1 << 16);

        if (image.width() != width || image.height() != height ||
            image.format() != QImage::Format_RGB32) {
            image = QImage(width, height, QImage::Format_RGB32);
        }
        uint8_t* destination[4] = {image.bits(), nullptr, nullptr, nullptr};
        int destinationStride[4] = {static_cast<int>(image.bytesPerLine()), 0, 0, 0};
        sws_scale(sws_, frame_->data, frame_->linesize, 0, height, destination, destinationStride);

        if (outPtsUs != nullptr) {
            *outPtsUs = frame_->pts >= 0 ? frame_->pts : ptsUs;
        }
        produced = true;
        av_frame_unref(frame_);
    }
    return produced;
}

}  // namespace pc
