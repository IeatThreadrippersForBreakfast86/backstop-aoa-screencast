#pragma once

// Backstop AOA Screencast wire protocol, version 1.
// The same layout is implemented by the Android app in Protocol.kt.
// All integers are little endian. See docs/PROTOCOL.md.

#include <cstdint>
#include <cstddef>
#include <cstring>
#include <vector>
#include <functional>

namespace pc {

constexpr uint16_t kMagic = 0xCA57;
constexpr uint8_t kVersion = 1;
constexpr size_t kHeaderSize = 16;
constexpr uint32_t kMaxPayload = 8u * 1024u * 1024u;

enum MsgType : uint8_t {
    kHello = 1,
    kHelloAck = 2,
    kConfig = 3,
    kVideo = 4,
    kStats = 5,
    kStop = 6,
    kPing = 7,
    kPong = 8,
    kKeyframeRequest = 9,
    kSetBitrate = 10,
    kHeartbeat = 11,
};

constexpr uint8_t kVideoFlagKeyframe = 1;
constexpr size_t kVideoHeaderSize = 28;

struct Crc32Table {
    uint32_t table[256];
    Crc32Table() {
        for (uint32_t i = 0; i < 256; ++i) {
            uint32_t c = i;
            for (int k = 0; k < 8; ++k) {
                c = (c & 1u) ? (0xEDB88320u ^ (c >> 1)) : (c >> 1);
            }
            table[i] = c;
        }
    }
};

inline uint32_t crc32(const uint8_t* data, size_t len) {
    static const Crc32Table t;
    uint32_t c = 0xFFFFFFFFu;
    for (size_t i = 0; i < len; ++i) {
        c = t.table[(c ^ data[i]) & 0xFFu] ^ (c >> 8);
    }
    return c ^ 0xFFFFFFFFu;
}

inline uint16_t readU16(const uint8_t* p) {
    return static_cast<uint16_t>(p[0] | (p[1] << 8));
}

inline uint32_t readU32(const uint8_t* p) {
    return static_cast<uint32_t>(p[0]) | (static_cast<uint32_t>(p[1]) << 8) |
           (static_cast<uint32_t>(p[2]) << 16) | (static_cast<uint32_t>(p[3]) << 24);
}

inline uint64_t readU64(const uint8_t* p) {
    uint64_t v = 0;
    for (int i = 7; i >= 0; --i) {
        v = (v << 8) | static_cast<uint64_t>(p[i]);
    }
    return v;
}

inline void putU16(std::vector<uint8_t>& out, uint16_t v) {
    out.push_back(static_cast<uint8_t>(v & 0xFF));
    out.push_back(static_cast<uint8_t>((v >> 8) & 0xFF));
}

inline void putU32(std::vector<uint8_t>& out, uint32_t v) {
    for (int i = 0; i < 4; ++i) out.push_back(static_cast<uint8_t>((v >> (8 * i)) & 0xFF));
}

inline void putU64(std::vector<uint8_t>& out, uint64_t v) {
    for (int i = 0; i < 8; ++i) out.push_back(static_cast<uint8_t>((v >> (8 * i)) & 0xFF));
}

struct VideoHeader {
    uint32_t seq = 0;
    uint8_t flags = 0;
    uint64_t captureTsUs = 0;
    uint16_t width = 0;
    uint16_t height = 0;
    uint32_t dataLen = 0;
    uint32_t crc = 0;

    bool keyframe() const { return (flags & kVideoFlagKeyframe) != 0; }
};

inline VideoHeader parseVideoHeader(const uint8_t* p) {
    VideoHeader h;
    h.seq = readU32(p);
    h.flags = p[4];
    h.captureTsUs = readU64(p + 8);
    h.width = readU16(p + 16);
    h.height = readU16(p + 18);
    h.dataLen = readU32(p + 20);
    h.crc = readU32(p + 24);
    return h;
}

inline std::vector<uint8_t> buildMessage(uint8_t type, const std::vector<uint8_t>& payload,
                                         uint64_t timestampUs) {
    std::vector<uint8_t> out;
    out.reserve(kHeaderSize + payload.size());
    putU16(out, kMagic);
    out.push_back(kVersion);
    out.push_back(type);
    putU32(out, static_cast<uint32_t>(payload.size()));
    putU64(out, timestampUs);
    out.insert(out.end(), payload.begin(), payload.end());
    return out;
}

// Incremental parser that resynchronises on a lost byte.
class StreamParser {
public:
    using Handler = std::function<void(uint8_t type, const uint8_t* payload, uint32_t len)>;

    void reset() { buf_.clear(); }

    void feed(const uint8_t* data, size_t len, const Handler& handler) {
        if (buf_.empty() && len > 0) {
            buf_.assign(data, data + len);
            data = nullptr;
            len = 0;
        } else if (len > 0) {
            buf_.insert(buf_.end(), data, data + len);
        }
        if (buf_.size() > 24u * 1024u * 1024u) {
            buf_.clear();
            return;
        }

        size_t offset = 0;
        while (buf_.size() - offset >= kHeaderSize) {
            const uint8_t* p = buf_.data() + offset;
            const uint16_t magic = readU16(p);
            if (magic != kMagic) {
                ++offset;
                continue;
            }
            const uint8_t version = p[2];
            const uint8_t type = p[3];
            const uint32_t payloadLen = readU32(p + 4);
            if (version != kVersion || payloadLen > kMaxPayload) {
                ++offset;
                continue;
            }
            if (buf_.size() - offset - kHeaderSize < payloadLen) break;
            handler(type, p + kHeaderSize, payloadLen);
            offset += kHeaderSize + payloadLen;
        }
        if (offset > 0) {
            buf_.erase(buf_.begin(), buf_.begin() + static_cast<long>(offset));
        }
    }

private:
    std::vector<uint8_t> buf_;
};

}  // namespace pc
