// SPDX-License-Identifier: GPL-3.0-only
#pragma once

#include <array>
#include <cstddef>
#include <string>
#include <vector>

namespace heliboard_model {

// The 26 input-embedding rows a tap is blended from, one per lowercase
// letter, plus the token id each row belongs to from letter-embeddings.json.
struct LetterTable {
    int n_embd = 0;
    std::array<int, 26> token_ids{};
    std::vector<float> rows;  // 26 * n_embd, row-major

    const float* row_for_token(int token_id, int* row_index = nullptr) const;
};

// Reads letter-embeddings.f32 and its JSON beside it, checks their format and
// checksum, and returns the rows.  Throws std::runtime_error on any mismatch.
LetterTable load_letter_table(const std::string& directory, int expected_n_embd);

}  // namespace heliboard_model
