// SPDX-License-Identifier: GPL-3.0-only
//
// Just enough JSON to read letter-embeddings.json.  The file is small and
// written by our own exporter; a full parser would only add code to audit.
#pragma once

#include <cstdint>
#include <map>
#include <memory>
#include <string>
#include <vector>

namespace heliboard_model {

class JsonValue {
public:
    enum class Type { Null, Bool, Number, String, Array, Object };

    Type type = Type::Null;
    bool boolean = false;
    double number = 0.0;
    std::string string;
    std::vector<JsonValue> array;
    std::map<std::string, JsonValue> object;

    const JsonValue* field(const std::string& key) const {
        if (type != Type::Object) {
            return nullptr;
        }
        auto it = object.find(key);
        return it == object.end() ? nullptr : &it->second;
    }
};

// Parses one JSON value from text; throws std::runtime_error with a position
// when it is not valid JSON.
JsonValue parse_json(const std::string& text);

}  // namespace heliboard_model
