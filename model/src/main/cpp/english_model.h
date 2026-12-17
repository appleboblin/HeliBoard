// SPDX-License-Identifier: GPL-3.0-only
#pragma once

#include <cstdint>
#include <memory>
#include <string>
#include <vector>

namespace heliboard_model {

struct WordScore {
    std::string word;
    double score = 0.0;
};

// Runs the English GGUF file through llama.cpp: tokenization, tap embeddings
// on llama_batch.embd, cached prompt positions, and the beam word search.
// One instance is meant to be driven from one worker thread at a time.
class EnglishModel {
public:
    EnglishModel(
        const std::string& gguf_path,
        const std::string& letters_dir,
        int n_ctx = 256,
        int threads = 0);
    ~EnglishModel();

    EnglishModel(const EnglishModel&) = delete;
    EnglishModel& operator=(const EnglishModel&) = delete;

    int n_embd() const;
    int n_vocab() const;
    int bos_token() const;
    int eos_token() const;
    int typed_start_token() const;
    int typed_end_token() const;
    long long fed_positions() const;

    // The token ids of the 26 letter rows, in a-to-z order.
    std::vector<int> letter_token_ids() const;

    std::vector<int> tokenize(const std::string& text) const;

    // The beam word search over the next word after prompt ids.
    // prompt_ids holds 0 at each tap position, as make_prompt writes it; each
    // tap is a blend of its letter rows fed through llama_batch.embd.
    std::vector<WordScore> words(
        const std::vector<int>& prompt_ids,
        const std::vector<int>& tap_positions,
        const std::vector<std::vector<int>>& tap_letter_ids,
        const std::vector<std::vector<float>>& tap_weights,
        int top = 3,
        int beam = 4,
        int max_word_tokens = 12);

    // Asks the search running on another thread to stop at its next step.
    void cancel_search();

    // The text of a sequence of token ids, as word_search decodes it.
    std::string decode_word(const std::vector<int>& word) const;

private:
    struct Impl;
    std::unique_ptr<Impl> impl_;
};

}  // namespace heliboard_model
