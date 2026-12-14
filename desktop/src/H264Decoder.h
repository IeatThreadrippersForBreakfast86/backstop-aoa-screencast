#pragma once

#include <QImage>

#include <cstdint>
#include <string>

struct AVCodecContext;
struct AVPacket;
struct AVFrame;
struct SwsContext;

namespace pc {

/** Thin FFmpeg H.264 decoder that outputs one RGB32 QImage per decoded picture. */
class H264Decoder {
public:
    H264Decoder() = default;
    ~H264Decoder();

    H264Decoder(const H264Decoder&) = delete;
    H264Decoder& operator=(const H264Decoder&) = delete;

    /** New decoder; csd is the concatenated SPS/PPS from the phone (Annex B). */
    bool open(const uint8_t* csd, size_t csdSize, std::string& error);
    void close();

    bool isOpen() const { return context_ != nullptr; }

    bool decode(const uint8_t* data, size_t size, int64_t ptsUs, int64_t* outPtsUs, QImage& image,
                std::string& error);

private:
    AVCodecContext* context_ = nullptr;
    AVPacket* packet_ = nullptr;
    AVFrame* frame_ = nullptr;
    SwsContext* sws_ = nullptr;
    int swsWidth_ = 0;
    int swsHeight_ = 0;
};

}  // namespace pc
