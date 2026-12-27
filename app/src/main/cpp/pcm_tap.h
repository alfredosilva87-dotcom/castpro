#ifndef PCM_TAP_H
#define PCM_TAP_H

#include <atomic>
#include <cstdint>
#include <cstring>
#include <mutex>
#include <vector>

/*
 * Copy of the decoded sound for speech recognition, taken before any playout delay:
 * 16 kHz mono, in records of [int64 pts us][int32 samples][int16 pcm...], native byte order.
 * Producer is the decoder thread, never the audio callback, so a mutex is fine.
 */
class PcmTap {
public:
    static constexpr int RATE = 16000;

    void enable(bool on) {
        std::lock_guard<std::mutex> lk(mLock);
        mOn.store(on, std::memory_order_relaxed);
        mBuf.clear();
        mAcc = 0; mCount = 0; mPhase = 0;
    }

    void write(const int16_t *pcm, size_t frames, int channels, int sampleRate, int64_t ptsNs) {
        if (!mOn.load(std::memory_order_relaxed) || ptsNs == 0 || frames == 0) return;
        std::lock_guard<std::mutex> lk(mLock);
        if (mBuf.size() > MAX_BYTES) mBuf.clear();  // nobody is reading: keep only recent sound
        const size_t head = mBuf.size();
        mBuf.resize(head + HEADER);
        int32_t n = 0;
        for (size_t i = 0; i < frames; i++) {
            int32_t s = 0;
            for (int c = 0; c < channels; c++) s += pcm[i * channels + c];
            // average of the input frames under each output sample: resamples and low-passes
            mAcc += s / channels;
            mCount++;
            mPhase += RATE;
            if (mPhase >= sampleRate) {
                mPhase -= sampleRate;
                const int16_t v = (int16_t)(mAcc / mCount);
                mAcc = 0; mCount = 0;
                const auto *b = reinterpret_cast<const uint8_t *>(&v);
                mBuf.insert(mBuf.end(), b, b + sizeof(v));
                n++;
            }
        }
        const int64_t us = ptsNs / 1000;
        memcpy(&mBuf[head], &us, sizeof(us));
        memcpy(&mBuf[head + sizeof(us)], &n, sizeof(n));
    }

    // whole records only; bytes copied
    size_t read(uint8_t *dst, size_t cap) {
        std::lock_guard<std::mutex> lk(mLock);
        size_t end = 0;
        while (end + HEADER <= mBuf.size()) {
            int32_t n;
            memcpy(&n, &mBuf[end + sizeof(int64_t)], sizeof(n));
            const size_t next = end + HEADER + (size_t)n * sizeof(int16_t);
            if (next > cap) break;
            end = next;
        }
        if (end == 0) return 0;
        memcpy(dst, mBuf.data(), end);
        mBuf.erase(mBuf.begin(), mBuf.begin() + (ptrdiff_t)end);
        return end;
    }

private:
    static constexpr size_t HEADER = sizeof(int64_t) + sizeof(int32_t);
    static constexpr size_t MAX_BYTES = RATE * sizeof(int16_t) * 4;

    std::atomic<bool> mOn{false};
    std::mutex mLock;
    std::vector<uint8_t> mBuf;
    int64_t mAcc = 0;
    int mCount = 0;
    int mPhase = 0;
};

#endif  // PCM_TAP_H
