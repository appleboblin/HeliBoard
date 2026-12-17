// SPDX-License-Identifier: GPL-3.0-only
//
// The app's native model layer.  The behaviour follows the Python scoring
// code in appleboblin/keyboard-model (Apache-2.0): LlamaRunner.logits in
// keyboard_model/llama_backend.py and WordSearch in keyboard_model/evaluate.py.
#include "english_model.h"

#include "letter_table.h"

#include "llama.h"

#include <algorithm>
#include <atomic>
#include <cmath>
#include <cstdio>
#include <cstring>
#include <limits>
#include <mutex>
#include <stdexcept>
#include <string>
#include <vector>

namespace heliboard_model {
namespace {

constexpr int kDefaultContext = 256;
// One decode step handles one position per beam sequence; two threads are
// enough for that on the phone without dragging in the little cores.
constexpr int kDefaultThreads = 2;
// The prompt sequence is seq 0, so the context holds up to kMaxBeam + 1
// sequences.  The extra KV cells let all live hypotheses cover a word at once.
constexpr int kMaxBeam = 8;
constexpr int kDefaultMaxWordTokens = 12;
constexpr const char* kSpaceMarker = "\xE2\x96\x81";  // SentencePiece's ▁

void llama_log_callback(enum ggml_log_level level, const char* text, void*) {
    if (level == GGML_LOG_LEVEL_ERROR) {
        std::fputs(text, stderr);
    }
}

void init_llama_backend() {
    static std::once_flag once;
    std::call_once(once, [] {
        llama_log_set(&llama_log_callback, nullptr);
        llama_backend_init();
    });
}

int default_threads() {
    return kDefaultThreads;
}

struct InputItem {
    bool is_token = true;
    int token = 0;
    std::vector<float> embedding;  // n_embd floats when !is_token
};

bool same_item(const InputItem& first, const InputItem& second) {
    if (first.is_token != second.is_token) {
        return false;
    }
    if (first.is_token) {
        return first.token == second.token;
    }
    if (first.embedding.size() != second.embedding.size()) {
        return false;
    }
    if (first.embedding.empty()) {
        return true;
    }
    return std::memcmp(
               first.embedding.data(),
               second.embedding.data(),
               first.embedding.size() * sizeof(float)) == 0;
}

void fill_batch(struct llama_batch* batch, int count, int first_position, bool last_logits) {
    batch->n_tokens = count;
    for (int i = 0; i < count; ++i) {
        batch->pos[i] = first_position + i;
        batch->n_seq_id[i] = 1;
        batch->seq_id[i][0] = 0;
        batch->logits[i] = (last_logits && i == count - 1) ? 1 : 0;
    }
}

bool is_ascii_space(char c) {
    return c == ' ' || c == '\t' || c == '\n' || c == '\r' || c == '\v' || c == '\f';
}

std::string strip_ascii_space(const std::string& text) {
    std::size_t first = 0;
    while (first < text.size() && is_ascii_space(text[first])) {
        ++first;
    }
    std::size_t last = text.size();
    while (last > first && is_ascii_space(text[last - 1])) {
        --last;
    }
    return text.substr(first, last - first);
}

std::vector<float> log_softmax(const std::vector<float>& logits) {
    if (logits.empty()) {
        return {};
    }
    float maximum = logits[0];
    for (const float value : logits) {
        if (value > maximum) {
            maximum = value;
        }
    }
    double sum = 0.0;
    for (const float value : logits) {
        sum += std::exp(static_cast<double>(value) - static_cast<double>(maximum));
    }
    const double log_sum_exp = static_cast<double>(maximum) + std::log(sum);
    std::vector<float> output(logits.size());
    for (std::size_t i = 0; i < logits.size(); ++i) {
        output[i] = static_cast<float>(static_cast<double>(logits[i]) - log_sum_exp);
    }
    return output;
}

}  // namespace

struct EnglishModel::Impl {
    struct llama_model* model = nullptr;
    struct llama_context* context = nullptr;
    const struct llama_vocab* vocab = nullptr;
    struct llama_batch token_batch{};
    struct llama_batch embed_batch{};
    bool token_batch_ready = false;
    bool embed_batch_ready = false;

    int n_ctx = kDefaultContext;
    int n_embd = 0;
    int n_vocab = 0;
    int threads = 1;
    int bos_id = -1;
    int eos_id = -1;
    int pad_id = -1;
    int typed_start_id = -1;
    int typed_end_id = -1;

    LetterTable letters;
    std::vector<std::uint8_t> start_mask;
    std::vector<std::uint8_t> continue_mask;

    std::vector<InputItem> fed;
    long long fed_positions = 0;
    std::atomic<std::uint64_t> cancel_generation{0};

    ~Impl() {
        if (token_batch_ready) {
            llama_batch_free(token_batch);
        }
        if (embed_batch_ready) {
            llama_batch_free(embed_batch);
        }
        if (context != nullptr) {
            llama_free(context);
        }
        if (model != nullptr) {
            llama_model_free(model);
        }
    }

    int find_token(const std::string& piece) const {
        for (int id = 0; id < n_vocab; ++id) {
            const char* text = llama_vocab_get_text(vocab, id);
            if (text != nullptr && piece == text) {
                return id;
            }
        }
        return -1;
    }

    std::vector<float> blend_tap(
        const std::vector<int>& letter_ids,
        const std::vector<float>& weights) const {
        if (letter_ids.size() != weights.size()) {
            throw std::invalid_argument("a tap's letter ids and weights differ in length");
        }
        std::vector<float> row(static_cast<std::size_t>(n_embd), 0.0f);
        for (std::size_t i = 0; i < letter_ids.size(); ++i) {
            const float weight = weights[i];
            if (weight == 0.0f) {
                continue;
            }
            const float* letter_row = letters.row_for_token(letter_ids[i]);
            if (letter_row == nullptr) {
                throw std::invalid_argument(
                    "tap letter token " + std::to_string(letter_ids[i]) +
                    " is not in letter-embeddings.f32");
            }
            for (int d = 0; d < n_embd; ++d) {
                row[static_cast<std::size_t>(d)] += weight * letter_row[d];
            }
        }
        return row;
    }

    std::vector<float> logits(const std::vector<InputItem>& items) {
        if (items.empty()) {
            throw std::invalid_argument("nothing to feed");
        }
        if (items.size() > static_cast<std::size_t>(n_ctx)) {
            throw std::invalid_argument(
                std::to_string(items.size()) + " positions do not fit a context of " +
                std::to_string(n_ctx));
        }
        for (const InputItem& item : items) {
            if (!item.is_token &&
                item.embedding.size() != static_cast<std::size_t>(n_embd)) {
                throw std::invalid_argument(
                    "tap rows are " + std::to_string(item.embedding.size()) +
                    " wide; the model takes " + std::to_string(n_embd));
            }
        }

        std::size_t common = 0;
        while (common < fed.size() && common < items.size() &&
               same_item(fed[common], items[common])) {
            ++common;
        }
        // The last position is always fed again: its logits are the answer.
        common = std::min(common, items.size() - 1);
        if (!llama_memory_seq_rm(
                llama_get_memory(context), 0, static_cast<llama_pos>(common), -1)) {
            throw std::runtime_error("llama.cpp could not trim its cache");
        }
        fed.resize(common);

        std::size_t position = common;
        while (position < items.size()) {
            const bool is_token = items[position].is_token;
            std::size_t end = position;
            while (end < items.size() && items[end].is_token == is_token) {
                ++end;
            }
            const bool last = end == items.size();
            const int count = static_cast<int>(end - position);
            int status = 0;
            if (is_token) {
                for (int i = 0; i < count; ++i) {
                    token_batch.token[i] = items[position + static_cast<std::size_t>(i)].token;
                }
                fill_batch(&token_batch, count, static_cast<int>(position), last);
                status = llama_decode(context, token_batch);
            } else {
                for (int i = 0; i < count; ++i) {
                    const auto& embedding =
                        items[position + static_cast<std::size_t>(i)].embedding;
                    std::memcpy(
                        embed_batch.embd + static_cast<std::size_t>(i) * n_embd,
                        embedding.data(),
                        static_cast<std::size_t>(n_embd) * sizeof(float));
                }
                fill_batch(&embed_batch, count, static_cast<int>(position), last);
                status = llama_decode(context, embed_batch);
            }
            if (status != 0) {
                llama_memory_seq_rm(llama_get_memory(context), 0, 0, -1);
                fed.clear();
                throw std::runtime_error(
                    "llama_decode failed with status " + std::to_string(status));
            }
            for (std::size_t i = position; i < end; ++i) {
                fed.push_back(items[i]);
            }
            fed_positions += static_cast<long long>(count);
            position = end;
        }

        const float* logits_pointer = llama_get_logits_ith(context, -1);
        if (logits_pointer == nullptr) {
            throw std::runtime_error("llama.cpp returned no logits");
        }
        return std::vector<float>(logits_pointer, logits_pointer + n_vocab);
    }

    std::string decode_word(const std::vector<int>& word) const {
        std::string text;
        for (const int token : word) {
            char buffer[256];
            int written = llama_token_to_piece(
                vocab, token, buffer, static_cast<int>(sizeof(buffer)), 0, false);
            if (written < 0) {
                const int needed = -written;
                std::string large(static_cast<std::size_t>(needed), '\0');
                written = llama_token_to_piece(
                    vocab, token, large.data(), needed, 0, false);
                if (written < 0) {
                    throw std::runtime_error(
                        "llama.cpp could not decode token " + std::to_string(token));
                }
                text.append(large.data(), static_cast<std::size_t>(written));
            } else {
                text.append(buffer, static_cast<std::size_t>(written));
            }
        }
        return strip_ascii_space(text);
    }

    std::vector<WordScore> word_search(
        const std::vector<InputItem>& prompt,
        int top,
        int beam,
        int max_word_tokens) {
        struct Live {
            std::vector<int> word;
            double score = 0.0;
            int seq_id = -1;
        };
        struct Finished {
            std::string word;
            double score = 0.0;
        };
        struct Grown {
            double score = 0.0;
            std::vector<int> word;
            int parent = -1;
            int token = -1;
        };
        struct SeqCleanup {
            struct llama_context* context = nullptr;
            int max_seq = 0;
            ~SeqCleanup() {
                if (context == nullptr) {
                    return;
                }
                for (int seq = 1; seq <= max_seq; ++seq) {
                    llama_memory_seq_rm(llama_get_memory(context), seq, 0, -1);
                }
            }
        };

        SeqCleanup cleanup{context, beam};
        for (int seq = 1; seq <= beam; ++seq) {
            llama_memory_seq_rm(llama_get_memory(context), seq, 0, -1);
        }
        const std::uint64_t generation =
            cancel_generation.load(std::memory_order_relaxed);
        const auto cancelled = [this, generation]() {
            return cancel_generation.load(std::memory_order_relaxed) != generation;
        };

        if (cancelled()) {
            return {};
        }
        // Fills seq 0 with the prompt, reusing its cached prefix from earlier
        // searches.  Every beam sequence is copied from seq 0 from there.
        const std::vector<float> prompt_logits = logits(prompt);
        if (cancelled()) {
            return {};
        }

        const int prompt_positions = static_cast<int>(prompt.size());
        std::vector<Live> live(1);
        live[0].seq_id = -1;
        std::vector<std::vector<float>> row_logprobs;
        row_logprobs.push_back(log_softmax(prompt_logits));
        std::vector<Finished> finished;
        const int steps = max_word_tokens + 1;
        const std::size_t beam_size = static_cast<std::size_t>(beam);

        for (int step = 0; step < steps && !live.empty(); ++step) {
            if (cancelled()) {
                return {};
            }
            const std::vector<std::uint8_t>& mask =
                step == 0 ? start_mask : continue_mask;
            std::vector<std::vector<std::pair<float, int>>> top_rows;
            top_rows.reserve(live.size());
            for (const auto& row : row_logprobs) {
                std::vector<std::pair<float, int>> candidates;
                for (int token = 0; token < n_vocab; ++token) {
                    if (mask[token] == 0) {
                        continue;
                    }
                    const float value = row[static_cast<std::size_t>(token)];
                    if (std::isinf(value) && value < 0.0f) {
                        continue;
                    }
                    candidates.emplace_back(value, token);
                }
                const std::size_t take = std::min(beam_size, candidates.size());
                std::partial_sort(
                    candidates.begin(),
                    candidates.begin() + static_cast<std::ptrdiff_t>(take),
                    candidates.end(),
                    [](const std::pair<float, int>& first, const std::pair<float, int>& second) {
                        if (first.first != second.first) {
                            return first.first > second.first;
                        }
                        return first.second < second.second;
                    });
                candidates.resize(take);
                top_rows.push_back(std::move(candidates));
            }

            std::vector<Grown> grown;
            for (std::size_t row_index = 0; row_index < live.size(); ++row_index) {
                const Live& hypothesis = live[row_index];
                for (const auto& candidate : top_rows[row_index]) {
                    const float value = candidate.first;
                    const int token = candidate.second;
                    if (token == eos_id) {
                        const std::string text = decode_word(hypothesis.word);
                        if (!text.empty()) {
                            const double total = hypothesis.score + static_cast<double>(value);
                            auto existing = std::find_if(
                                finished.begin(), finished.end(),
                                [&](const Finished& entry) { return entry.word == text; });
                            if (existing == finished.end()) {
                                finished.push_back({text, total});
                            } else if (total > existing->score) {
                                existing->score = total;
                            }
                        }
                    } else {
                        Grown option;
                        option.score = hypothesis.score + static_cast<double>(value);
                        option.word = hypothesis.word;
                        option.word.push_back(token);
                        option.parent = static_cast<int>(row_index);
                        option.token = token;
                        grown.push_back(std::move(option));
                    }
                }
            }

            std::stable_sort(
                grown.begin(), grown.end(),
                [](const Grown& first, const Grown& second) {
                    return first.score > second.score;
                });

            std::vector<double> finished_scores;
            finished_scores.reserve(finished.size());
            for (const Finished& entry : finished) {
                finished_scores.push_back(entry.score);
            }
            std::sort(finished_scores.begin(), finished_scores.end(), std::greater<double>());
            const double best_done =
                finished_scores.empty() ? -std::numeric_limits<double>::infinity()
                                        : finished_scores[0];

            std::vector<Grown> next_live;
            const std::size_t option_limit = std::min(beam_size, grown.size());
            for (std::size_t i = 0; i < option_limit; ++i) {
                const double score = grown[i].score;
                if (finished_scores.size() >= static_cast<std::size_t>(top) &&
                    score < finished_scores[static_cast<std::size_t>(top) - 1]) {
                    continue;
                }
                if (score < best_done - 20.0) {
                    continue;
                }
                next_live.push_back(std::move(grown[i]));
            }
            if (next_live.empty() || step + 1 >= steps) {
                break;
            }
            if (cancelled()) {
                return {};
            }

            std::vector<int> target_seq(next_live.size(), -1);
            if (step == 0) {
                // live[0] is the prompt in seq 0; copy its cache to every new
                // hypothesis and decode the first word token in one batch.
                for (std::size_t i = 0; i < next_live.size(); ++i) {
                    const int seq = static_cast<int>(i) + 1;
                    llama_memory_seq_cp(
                        llama_get_memory(context), 0, seq, 0, -1);
                    target_seq[i] = seq;
                }
            } else {
                std::vector<int> child_count(live.size(), 0);
                for (const Grown& candidate : next_live) {
                    ++child_count[static_cast<std::size_t>(candidate.parent)];
                }
                std::vector<bool> in_use(beam_size + 1, false);
                for (const Live& hypothesis : live) {
                    in_use[static_cast<std::size_t>(hypothesis.seq_id)] = true;
                }
                std::vector<int> free_sequences;
                for (int seq = 1; seq <= beam; ++seq) {
                    if (!in_use[static_cast<std::size_t>(seq)]) {
                        free_sequences.push_back(seq);
                    }
                }
                for (std::size_t parent = 0; parent < live.size(); ++parent) {
                    if (child_count[parent] == 0) {
                        llama_memory_seq_rm(
                            llama_get_memory(context), live[parent].seq_id, 0, -1);
                        free_sequences.push_back(live[parent].seq_id);
                    }
                }
                std::sort(free_sequences.begin(), free_sequences.end());
                std::vector<bool> parent_reused(live.size(), false);
                for (std::size_t i = 0; i < next_live.size(); ++i) {
                    const int parent = next_live[i].parent;
                    if (!parent_reused[static_cast<std::size_t>(parent)]) {
                        parent_reused[static_cast<std::size_t>(parent)] = true;
                        target_seq[i] = live[static_cast<std::size_t>(parent)].seq_id;
                    } else {
                        if (free_sequences.empty()) {
                            throw std::runtime_error(
                                "not enough sequences for the beam search");
                        }
                        const int seq = free_sequences.back();
                        free_sequences.pop_back();
                        llama_memory_seq_cp(
                            llama_get_memory(context),
                            live[static_cast<std::size_t>(parent)].seq_id,
                            seq, 0, -1);
                        target_seq[i] = seq;
                    }
                }
            }

            const int count = static_cast<int>(next_live.size());
            for (int i = 0; i < count; ++i) {
                token_batch.token[i] = next_live[static_cast<std::size_t>(i)].token;
                token_batch.pos[i] = prompt_positions + step;
                token_batch.n_seq_id[i] = 1;
                token_batch.seq_id[i][0] = target_seq[static_cast<std::size_t>(i)];
                token_batch.logits[i] = 1;
            }
            token_batch.n_tokens = count;
            const int status = llama_decode(context, token_batch);
            if (status != 0) {
                throw std::runtime_error(
                    "llama_decode failed with status " + std::to_string(status));
            }

            std::vector<std::vector<float>> next_logprobs;
            next_logprobs.reserve(static_cast<std::size_t>(count));
            for (int i = 0; i < count; ++i) {
                const float* logits_pointer = llama_get_logits_ith(context, i);
                if (logits_pointer == nullptr) {
                    throw std::runtime_error("llama.cpp returned no logits");
                }
                next_logprobs.push_back(log_softmax(std::vector<float>(
                    logits_pointer, logits_pointer + n_vocab)));
            }

            live.clear();
            live.reserve(static_cast<std::size_t>(count));
            for (int i = 0; i < count; ++i) {
                Live next;
                next.word = std::move(next_live[static_cast<std::size_t>(i)].word);
                next.score = next_live[static_cast<std::size_t>(i)].score;
                next.seq_id = target_seq[static_cast<std::size_t>(i)];
                live.push_back(std::move(next));
            }
            row_logprobs = std::move(next_logprobs);
        }

        std::stable_sort(
            finished.begin(), finished.end(),
            [](const Finished& first, const Finished& second) {
                return first.score > second.score;
            });
        std::vector<WordScore> result;
        const std::size_t count = std::min(static_cast<std::size_t>(top), finished.size());
        result.reserve(count);
        for (std::size_t i = 0; i < count; ++i) {
            result.push_back({finished[i].word, finished[i].score});
        }
        return result;
    }
};

EnglishModel::EnglishModel(
    const std::string& gguf_path,
    const std::string& letters_dir,
    int n_ctx,
    int threads)
    : impl_(std::make_unique<Impl>()) {
    if (gguf_path.empty()) {
        throw std::invalid_argument("no GGUF path given");
    }
    if (n_ctx <= 0) {
        throw std::invalid_argument("context size must be positive");
    }
    init_llama_backend();

    Impl& impl = *impl_;
    impl.n_ctx = n_ctx;
    impl.threads = threads > 0 ? threads : default_threads();

    struct llama_model_params model_params = llama_model_default_params();
    model_params.n_gpu_layers = 0;
    impl.model = llama_model_load_from_file(gguf_path.c_str(), model_params);
    if (impl.model == nullptr) {
        throw std::runtime_error("llama.cpp could not load " + gguf_path);
    }
    impl.vocab = llama_model_get_vocab(impl.model);
    if (impl.vocab == nullptr) {
        throw std::runtime_error("llama.cpp could not read the vocabulary of " + gguf_path);
    }
    impl.n_embd = llama_model_n_embd_inp(impl.model);
    impl.n_vocab = llama_vocab_n_tokens(impl.vocab);
    if (impl.n_embd <= 0 || impl.n_vocab <= 0) {
        throw std::runtime_error("model has no embedding width or vocabulary");
    }

    impl.bos_id = llama_vocab_bos(impl.vocab);
    impl.eos_id = llama_vocab_eos(impl.vocab);
    if (impl.bos_id < 0 || impl.bos_id >= impl.n_vocab ||
        impl.eos_id < 0 || impl.eos_id >= impl.n_vocab) {
        throw std::runtime_error("model has no BOS or EOS token");
    }
    impl.typed_start_id = impl.find_token("<typed_start>");
    impl.typed_end_id = impl.find_token("<typed_end>");
    if (impl.typed_start_id < 0 || impl.typed_end_id < 0) {
        throw std::runtime_error("model vocabulary has no <typed_start> or <typed_end>");
    }
    int unknown_id = -1;
    for (int id = 0; id < impl.n_vocab; ++id) {
        if ((llama_vocab_get_attr(impl.vocab, id) & LLAMA_TOKEN_ATTR_UNKNOWN) != 0) {
            unknown_id = id;
            break;
        }
    }
    impl.pad_id = llama_vocab_pad(impl.vocab);
    if (impl.pad_id < 0 || impl.pad_id >= impl.n_vocab) {
        impl.pad_id = unknown_id >= 0 ? unknown_id : 0;
    }

    impl.letters = load_letter_table(letters_dir, impl.n_embd);
    for (int letter = 0; letter < 26; ++letter) {
        const int token = impl.letters.token_ids[static_cast<std::size_t>(letter)];
        if (token < 0 || token >= impl.n_vocab) {
            throw std::runtime_error(
                "letter-embeddings.json token id " + std::to_string(token) +
                " is outside the vocabulary");
        }
        const char* text = llama_vocab_get_text(impl.vocab, token);
        const std::string expected(1, static_cast<char>('a' + letter));
        if (text == nullptr || expected != text) {
            throw std::runtime_error(
                "letter-embeddings.json maps row " + std::to_string(letter) +
                " to token " + std::to_string(token) +
                " instead of the piece '" + expected + "'");
        }
    }

    impl.start_mask.assign(static_cast<std::size_t>(impl.n_vocab), 0);
    impl.continue_mask.assign(static_cast<std::size_t>(impl.n_vocab), 0);
    for (int id = 0; id < impl.n_vocab; ++id) {
        if (id == impl.pad_id || id == impl.bos_id || id == impl.eos_id ||
            id == impl.typed_start_id || id == impl.typed_end_id) {
            continue;
        }
        const llama_token_attr attr = llama_vocab_get_attr(impl.vocab, id);
        if ((attr & (LLAMA_TOKEN_ATTR_UNKNOWN | LLAMA_TOKEN_ATTR_CONTROL)) != 0) {
            continue;
        }
        const char* raw = llama_vocab_get_text(impl.vocab, id);
        const std::string piece = raw != nullptr ? raw : "";
        if (piece == "<typed_start>" || piece == "<typed_end>" || piece == "<swipe>") {
            continue;
        }
        if (piece.compare(0, 3, kSpaceMarker) == 0) {
            if (piece.size() > 3) {
                impl.start_mask[static_cast<std::size_t>(id)] = 1;
            }
        } else {
            impl.continue_mask[static_cast<std::size_t>(id)] = 1;
        }
    }
    impl.continue_mask[static_cast<std::size_t>(impl.eos_id)] = 1;

    struct llama_context_params params = llama_context_default_params();
    // Unified KV cache shares the prompt cells between the beam sequences.
    // The extra cells beyond the prompt context hold one word per sequence.
    params.n_ctx = static_cast<std::uint32_t>(
        n_ctx + kMaxBeam * kDefaultMaxWordTokens);
    params.n_batch = static_cast<std::uint32_t>(n_ctx);
    params.n_ubatch = static_cast<std::uint32_t>(n_ctx);
    params.n_seq_max = static_cast<std::uint32_t>(kMaxBeam + 1);
    params.kv_unified = true;
    params.n_threads = impl.threads;
    params.n_threads_batch = impl.threads;
    params.no_perf = true;
    impl.context = llama_init_from_model(impl.model, params);
    if (impl.context == nullptr) {
        throw std::runtime_error("llama.cpp could not create a context for " + gguf_path);
    }
    impl.token_batch = llama_batch_init(n_ctx, 0, 1);
    impl.token_batch_ready = true;
    impl.embed_batch = llama_batch_init(n_ctx, impl.n_embd, 1);
    impl.embed_batch_ready = true;
}

EnglishModel::~EnglishModel() = default;

int EnglishModel::n_embd() const { return impl_->n_embd; }
int EnglishModel::n_vocab() const { return impl_->n_vocab; }
int EnglishModel::bos_token() const { return impl_->bos_id; }
int EnglishModel::eos_token() const { return impl_->eos_id; }
int EnglishModel::typed_start_token() const { return impl_->typed_start_id; }
int EnglishModel::typed_end_token() const { return impl_->typed_end_id; }
long long EnglishModel::fed_positions() const { return impl_->fed_positions; }

std::vector<int> EnglishModel::letter_token_ids() const {
    return std::vector<int>(
        impl_->letters.token_ids.begin(), impl_->letters.token_ids.end());
}

std::vector<int> EnglishModel::tokenize(const std::string& text) const {
    const Impl& impl = *impl_;
    int capacity = std::max(1, static_cast<int>(text.size()) + 16);
    while (true) {
        std::vector<llama_token> buffer(static_cast<std::size_t>(capacity));
        const int count = llama_tokenize(
            impl.vocab,
            text.data(),
            static_cast<int>(text.size()),
            buffer.data(),
            capacity,
            false,
            false);
        if (count >= 0) {
            return std::vector<int>(buffer.begin(), buffer.begin() + count);
        }
        const int needed = -count;
        if (needed <= capacity) {
            throw std::runtime_error(
                "llama.cpp could not tokenize text (status " + std::to_string(count) + ")");
        }
        capacity = needed + 16;
    }
}

std::vector<WordScore> EnglishModel::words(
    const std::vector<int>& prompt_ids,
    const std::vector<int>& tap_positions,
    const std::vector<std::vector<int>>& tap_letter_ids,
    const std::vector<std::vector<float>>& tap_weights,
    int top,
    int beam,
    int max_word_tokens) {
    Impl& impl = *impl_;
    if (top <= 0 || beam <= 0 || max_word_tokens <= 0) {
        throw std::invalid_argument("top, beam and max_word_tokens must be positive");
    }
    if (beam > kMaxBeam) {
        throw std::invalid_argument(
            "beam must be at most " + std::to_string(kMaxBeam));
    }
    if (prompt_ids.empty()) {
        throw std::invalid_argument("prompt is empty");
    }
    if (prompt_ids.size() > static_cast<std::size_t>(impl.n_ctx)) {
        throw std::invalid_argument(
            "prompt of " + std::to_string(prompt_ids.size()) +
            " positions does not fit a context of " + std::to_string(impl.n_ctx));
    }
    if (tap_positions.size() != tap_letter_ids.size() ||
        tap_positions.size() != tap_weights.size()) {
        throw std::invalid_argument("tap positions, letter ids and weights differ in number");
    }

    std::vector<InputItem> prompt;
    prompt.reserve(prompt_ids.size());
    for (const int token : prompt_ids) {
        if (token < 0 || token >= impl.n_vocab) {
            throw std::invalid_argument(
                "prompt token " + std::to_string(token) + " is outside the vocabulary");
        }
        InputItem item;
        item.is_token = true;
        item.token = token;
        prompt.push_back(std::move(item));
    }
    for (std::size_t tap_index = 0; tap_index < tap_positions.size(); ++tap_index) {
        const int position = tap_positions[tap_index];
        if (position < 0 || static_cast<std::size_t>(position) >= prompt.size()) {
            throw std::invalid_argument(
                "tap position " + std::to_string(position) + " is outside the prompt");
        }
        for (std::size_t earlier = 0; earlier < tap_index; ++earlier) {
            if (tap_positions[earlier] == position) {
                throw std::invalid_argument(
                    "two taps share position " + std::to_string(position));
            }
        }
        InputItem item;
        item.is_token = false;
        item.embedding = impl.blend_tap(tap_letter_ids[tap_index], tap_weights[tap_index]);
        prompt[static_cast<std::size_t>(position)] = std::move(item);
    }
    return impl.word_search(prompt, top, beam, max_word_tokens);
}

void EnglishModel::cancel_search() {
    impl_->cancel_generation.fetch_add(1, std::memory_order_relaxed);
}

std::string EnglishModel::decode_word(const std::vector<int>& word) const {
    for (const int token : word) {
        if (token < 0 || token >= impl_->n_vocab) {
            throw std::invalid_argument(
                "token " + std::to_string(token) + " is outside the vocabulary");
        }
    }
    return impl_->decode_word(word);
}

}  // namespace heliboard_model
