// SPDX-License-Identifier: GPL-3.0-only
//
// A small SHA-256 for checking the letter file against its JSON.
#pragma once

#include <array>
#include <cstddef>
#include <cstdint>
#include <string>

namespace heliboard_model {

class Sha256 {
public:
    Sha256();
    void update(const void* data, std::size_t size);
    void update(const std::string& text) { update(text.data(), text.size()); }
    std::array<std::uint8_t, 32> finish();

private:
    void transform(const std::uint8_t block[64]);

    std::uint32_t state_[8];
    std::uint64_t bit_count_ = 0;
    std::uint8_t buffer_[64];
    std::size_t buffered_ = 0;
};

std::string sha256_hex(const void* data, std::size_t size);
inline std::string sha256_hex(const std::string& data) {
    return sha256_hex(data.data(), data.size());
}

}  // namespace heliboard_model
