// SPDX-License-Identifier: GPL-3.0-only
#include "letter_table.h"

#include "json.h"
#include "sha256.h"

#include <cmath>
#include <cstdint>
#include <cstring>
#include <fstream>
#include <limits>
#include <stdexcept>

namespace heliboard_model {
namespace {

constexpr const char* kLettersName = "letter-embeddings.f32";
constexpr const char* kInfoName = "letter-embeddings.json";
constexpr const char* kLetters = "abcdefghijklmnopqrstuvwxyz";

std::string join_path(const std::string& directory, const char* name) {
    if (directory.empty()) {
        return name;
    }
    if (directory.back() == '/' || directory.back() == '\\') {
        return directory + name;
    }
    return directory + "/" + name;
}

std::string read_text(const std::string& path) {
    std::ifstream file(path, std::ios::binary);
    if (!file) {
        throw std::runtime_error("cannot open " + path);
    }
    return std::string(
        std::istreambuf_iterator<char>(file),
        std::istreambuf_iterator<char>());
}

std::vector<unsigned char> read_bytes(const std::string& path) {
    std::ifstream file(path, std::ios::binary | std::ios::ate);
    if (!file) {
        throw std::runtime_error("cannot open " + path);
    }
    const std::streamoff size = file.tellg();
    if (size < 0) {
        throw std::runtime_error("cannot read size of " + path);
    }
    file.seekg(0, std::ios::beg);
    std::vector<unsigned char> bytes(static_cast<std::size_t>(size));
    if (!bytes.empty() && !file.read(
            reinterpret_cast<char*>(bytes.data()),
            static_cast<std::streamsize>(bytes.size()))) {
        throw std::runtime_error("cannot read " + path);
    }
    return bytes;
}

const JsonValue& require_field(
    const JsonValue& object,
    const std::string& key,
    JsonValue::Type type,
    const std::string& path) {
    const JsonValue* value = object.field(key);
    if (value == nullptr || value->type != type) {
        throw std::runtime_error(path + " is missing " + key + " or has the wrong type");
    }
    return *value;
}

bool is_whole_number(double value) {
    return std::isfinite(value) && std::floor(value) == value &&
           value >= static_cast<double>(std::numeric_limits<int>::min()) &&
           value <= static_cast<double>(std::numeric_limits<int>::max());
}

int require_int(const JsonValue& object, const std::string& key, const std::string& path) {
    const double number = require_field(object, key, JsonValue::Type::Number, path).number;
    if (!is_whole_number(number)) {
        throw std::runtime_error(path + ": " + key + " is not an integer");
    }
    return static_cast<int>(number);
}

bool is_hex_digest(const std::string& text) {
    if (text.size() != 64) {
        return false;
    }
    for (const char c : text) {
        const bool digit = c >= '0' && c <= '9';
        const bool lower = c >= 'a' && c <= 'f';
        if (!digit && !lower) {
            return false;
        }
    }
    return true;
}

}  // namespace

const float* LetterTable::row_for_token(int token_id, int* row_index) const {
    for (int index = 0; index < 26; ++index) {
        if (token_ids[index] == token_id) {
            if (row_index != nullptr) {
                *row_index = index;
            }
            return rows.data() + static_cast<std::size_t>(index) * n_embd;
        }
    }
    return nullptr;
}

LetterTable load_letter_table(const std::string& directory, int expected_n_embd) {
    if (expected_n_embd <= 0) {
        throw std::runtime_error("model embedding width is not positive");
    }
    const std::string info_path = join_path(directory, kInfoName);
    const std::string rows_path = join_path(directory, kLettersName);

    JsonValue info;
    try {
        info = parse_json(read_text(info_path));
    } catch (const std::exception& error) {
        throw std::runtime_error(info_path + ": " + error.what());
    }
    if (info.type != JsonValue::Type::Object) {
        throw std::runtime_error(info_path + " is not a JSON object");
    }

    if (require_int(info, "schema", info_path) != 1) {
        throw std::runtime_error(info_path + ": unsupported schema");
    }
    if (require_field(info, "letters", JsonValue::Type::String, info_path).string != kLetters) {
        throw std::runtime_error(info_path + ": letters must be a to z");
    }
    if (require_field(info, "dtype", JsonValue::Type::String, info_path).string != "float32") {
        throw std::runtime_error(info_path + ": dtype must be float32");
    }
    if (require_field(info, "byte_order", JsonValue::Type::String, info_path).string != "little") {
        throw std::runtime_error(info_path + ": byte_order must be little");
    }
    if (require_int(info, "rows", info_path) != 26) {
        throw std::runtime_error(info_path + ": rows must be 26");
    }
    const int n_embd = require_int(info, "n_embd", info_path);
    if (n_embd <= 0 || n_embd != expected_n_embd) {
        throw std::runtime_error(
            info_path + ": n_embd is " + std::to_string(n_embd) +
            ", the model takes " + std::to_string(expected_n_embd));
    }
    const std::string recorded_sha =
        require_field(info, "sha256", JsonValue::Type::String, info_path).string;
    if (!is_hex_digest(recorded_sha)) {
        throw std::runtime_error(info_path + ": sha256 is not 64 lowercase hex digits");
    }

    const JsonValue& token_ids =
        require_field(info, "token_ids", JsonValue::Type::Array, info_path);
    if (token_ids.array.size() != 26) {
        throw std::runtime_error(info_path + ": token_ids must have 26 entries");
    }

    const std::vector<unsigned char> bytes = read_bytes(rows_path);
    const std::size_t expected_bytes =
        static_cast<std::size_t>(26) * static_cast<std::size_t>(n_embd) * 4;
    if (bytes.size() != expected_bytes) {
        throw std::runtime_error(
            rows_path + " has " + std::to_string(bytes.size()) +
            " bytes; expected " + std::to_string(expected_bytes));
    }
    const std::string actual_sha = sha256_hex(bytes.data(), bytes.size());
    if (actual_sha != recorded_sha) {
        throw std::runtime_error(
            rows_path + " does not match the sha256 in " + info_path);
    }

    LetterTable table;
    table.n_embd = n_embd;
    table.rows.resize(static_cast<std::size_t>(26) * n_embd);
    for (std::size_t index = 0; index < 26; ++index) {
        const JsonValue& entry = token_ids.array[index];
        if (entry.type != JsonValue::Type::Number || !is_whole_number(entry.number) ||
            entry.number < 0 || entry.number > std::numeric_limits<int>::max()) {
            throw std::runtime_error(info_path + ": token_ids must be token ids");
        }
        const int token_id = static_cast<int>(entry.number);
        for (std::size_t earlier = 0; earlier < index; ++earlier) {
            if (table.token_ids[earlier] == token_id) {
                throw std::runtime_error(info_path + ": token_ids are not unique");
            }
        }
        table.token_ids[index] = token_id;
    }

    for (std::size_t index = 0; index < table.rows.size(); ++index) {
        const std::size_t offset = index * 4;
        const std::uint32_t bits =
            static_cast<std::uint32_t>(bytes[offset]) |
            (static_cast<std::uint32_t>(bytes[offset + 1]) << 8) |
            (static_cast<std::uint32_t>(bytes[offset + 2]) << 16) |
            (static_cast<std::uint32_t>(bytes[offset + 3]) << 24);
        std::memcpy(&table.rows[index], &bits, sizeof(float));
    }
    return table;
}

}  // namespace heliboard_model
