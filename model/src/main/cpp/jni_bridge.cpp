// SPDX-License-Identifier: GPL-3.0-only
#include "english_model.h"

#include <jni.h>

#include <limits>
#include <stdexcept>
#include <string>
#include <vector>

namespace {

using heliboard_model::EnglishModel;
using heliboard_model::WordScore;

void throw_java(JNIEnv* env, const std::string& message) {
    if (env->ExceptionCheck()) {
        return;
    }
    jclass exception = env->FindClass("java/lang/IllegalArgumentException");
    if (exception != nullptr) {
        env->ThrowNew(exception, message.c_str());
    }
}

EnglishModel* from_handle(jlong handle) {
    if (handle == 0) {
        throw std::invalid_argument("EnglishModel handle is closed");
    }
    return reinterpret_cast<EnglishModel*>(static_cast<intptr_t>(handle));
}

std::string from_java_string(JNIEnv* env, jstring text) {
    const char* chars = env->GetStringUTFChars(text, nullptr);
    if (chars == nullptr) {
        throw std::bad_alloc();
    }
    std::string result(chars);
    env->ReleaseStringUTFChars(text, chars);
    return result;
}

std::vector<int> from_int_array(JNIEnv* env, jintArray array) {
    const jsize size = env->GetArrayLength(array);
    std::vector<int> values(static_cast<std::size_t>(size));
    if (size > 0) {
        env->GetIntArrayRegion(array, 0, size, reinterpret_cast<jint*>(values.data()));
    }
    return values;
}

std::vector<float> from_float_array(JNIEnv* env, jfloatArray array) {
    const jsize size = env->GetArrayLength(array);
    std::vector<float> values(static_cast<std::size_t>(size));
    if (size > 0) {
        env->GetFloatArrayRegion(array, 0, size, reinterpret_cast<jfloat*>(values.data()));
    }
    return values;
}

jobject make_native_word(
    JNIEnv* env,
    jclass word_class,
    jmethodID constructor,
    const WordScore& score) {
    const std::size_t size = score.word.size();
    if (size > static_cast<std::size_t>(std::numeric_limits<jsize>::max())) {
        throw std::length_error("word is too long for a Java byte array");
    }
    jbyteArray bytes = env->NewByteArray(static_cast<jsize>(size));
    if (bytes == nullptr) {
        return nullptr;
    }
    if (size > 0) {
        env->SetByteArrayRegion(
            bytes, 0, static_cast<jsize>(size),
            reinterpret_cast<const jbyte*>(score.word.data()));
    }
    jobject word = env->NewObject(
        word_class, constructor, bytes, static_cast<jdouble>(score.score));
    env->DeleteLocalRef(bytes);
    return word;
}

}  // namespace

extern "C" {

JNIEXPORT jlong JNICALL
Java_helium314_keyboard_model_EnglishModel_nativeOpen(
    JNIEnv* env,
    jobject,
    jstring gguf_path,
    jstring letters_dir,
    jint n_ctx,
    jint threads) {
    try {
        const std::string gguf = from_java_string(env, gguf_path);
        const std::string letters = from_java_string(env, letters_dir);
        auto* model = new EnglishModel(gguf, letters, n_ctx, threads);
        return static_cast<jlong>(reinterpret_cast<intptr_t>(model));
    } catch (const std::exception& error) {
        throw_java(env, error.what());
        return 0;
    }
}

JNIEXPORT void JNICALL
Java_helium314_keyboard_model_EnglishModel_nativeClose(JNIEnv*, jobject, jlong handle) {
    delete from_handle(handle);
}

JNIEXPORT jint JNICALL
Java_helium314_keyboard_model_EnglishModel_nativeNEmbd(JNIEnv* env, jobject, jlong handle) {
    try {
        return from_handle(handle)->n_embd();
    } catch (const std::exception& error) {
        throw_java(env, error.what());
        return 0;
    }
}

JNIEXPORT jint JNICALL
Java_helium314_keyboard_model_EnglishModel_nativeNVocab(JNIEnv* env, jobject, jlong handle) {
    try {
        return from_handle(handle)->n_vocab();
    } catch (const std::exception& error) {
        throw_java(env, error.what());
        return 0;
    }
}

JNIEXPORT jint JNICALL
Java_helium314_keyboard_model_EnglishModel_nativeBosToken(JNIEnv* env, jobject, jlong handle) {
    try {
        return from_handle(handle)->bos_token();
    } catch (const std::exception& error) {
        throw_java(env, error.what());
        return 0;
    }
}

JNIEXPORT jint JNICALL
Java_helium314_keyboard_model_EnglishModel_nativeEosToken(JNIEnv* env, jobject, jlong handle) {
    try {
        return from_handle(handle)->eos_token();
    } catch (const std::exception& error) {
        throw_java(env, error.what());
        return 0;
    }
}

JNIEXPORT jint JNICALL
Java_helium314_keyboard_model_EnglishModel_nativeTypedStartToken(
    JNIEnv* env, jobject, jlong handle) {
    try {
        return from_handle(handle)->typed_start_token();
    } catch (const std::exception& error) {
        throw_java(env, error.what());
        return 0;
    }
}

JNIEXPORT jint JNICALL
Java_helium314_keyboard_model_EnglishModel_nativeTypedEndToken(
    JNIEnv* env, jobject, jlong handle) {
    try {
        return from_handle(handle)->typed_end_token();
    } catch (const std::exception& error) {
        throw_java(env, error.what());
        return 0;
    }
}

JNIEXPORT jintArray JNICALL
Java_helium314_keyboard_model_EnglishModel_nativeLetterTokenIds(
    JNIEnv* env, jobject, jlong handle) {
    try {
        const std::vector<int> tokens = from_handle(handle)->letter_token_ids();
        jintArray result = env->NewIntArray(static_cast<jsize>(tokens.size()));
        if (result == nullptr) {
            return nullptr;
        }
        if (!tokens.empty()) {
            env->SetIntArrayRegion(
                result, 0, static_cast<jsize>(tokens.size()),
                reinterpret_cast<const jint*>(tokens.data()));
        }
        return result;
    } catch (const std::exception& error) {
        throw_java(env, error.what());
        return nullptr;
    }
}

JNIEXPORT jintArray JNICALL
Java_helium314_keyboard_model_EnglishModel_nativeTokenize(
    JNIEnv* env,
    jobject,
    jlong handle,
    jbyteArray text) {
    try {
        const jsize length = env->GetArrayLength(text);
        std::string bytes(static_cast<std::size_t>(length), '\0');
        if (length > 0) {
            env->GetByteArrayRegion(
                text, 0, length, reinterpret_cast<jbyte*>(bytes.data()));
        }
        const std::vector<int> tokens = from_handle(handle)->tokenize(bytes);
        jintArray result = env->NewIntArray(static_cast<jsize>(tokens.size()));
        if (result == nullptr) {
            return nullptr;
        }
        if (!tokens.empty()) {
            env->SetIntArrayRegion(
                result, 0, static_cast<jsize>(tokens.size()),
                reinterpret_cast<const jint*>(tokens.data()));
        }
        return result;
    } catch (const std::exception& error) {
        throw_java(env, error.what());
        return nullptr;
    }
}

JNIEXPORT jobjectArray JNICALL
Java_helium314_keyboard_model_EnglishModel_nativeWords(
    JNIEnv* env,
    jobject,
    jlong handle,
    jintArray input_ids,
    jintArray tap_positions,
    jintArray tap_offsets,
    jintArray flat_letter_ids,
    jfloatArray flat_weights,
    jint top,
    jint beam,
    jint max_word_tokens) {
    try {
        const std::vector<int> ids = from_int_array(env, input_ids);
        const std::vector<int> positions = from_int_array(env, tap_positions);
        const std::vector<int> offsets = from_int_array(env, tap_offsets);
        const std::vector<int> letter_ids = from_int_array(env, flat_letter_ids);
        const std::vector<float> weights = from_float_array(env, flat_weights);
        if (offsets.size() != positions.size() + 1) {
            throw std::invalid_argument("tap offsets do not match tap positions");
        }
        std::vector<std::vector<int>> tap_letter_ids;
        std::vector<std::vector<float>> tap_weights;
        tap_letter_ids.reserve(positions.size());
        tap_weights.reserve(positions.size());
        for (std::size_t index = 0; index < positions.size(); ++index) {
            const int begin = offsets[index];
            const int end = offsets[index + 1];
            if (begin < 0 || end < begin ||
                static_cast<std::size_t>(end) > letter_ids.size() ||
                static_cast<std::size_t>(end) > weights.size()) {
                throw std::invalid_argument("tap offsets are outside the flattened tap data");
            }
            tap_letter_ids.emplace_back(
                letter_ids.begin() + begin, letter_ids.begin() + end);
            tap_weights.emplace_back(weights.begin() + begin, weights.begin() + end);
        }
        const std::vector<WordScore> scores = from_handle(handle)->words(
            ids, positions, tap_letter_ids, tap_weights,
            top, beam, max_word_tokens);

        jclass word_class = env->FindClass("helium314/keyboard/model/NativeWord");
        if (word_class == nullptr) {
            return nullptr;
        }
        jmethodID constructor = env->GetMethodID(word_class, "<init>", "([BD)V");
        if (constructor == nullptr) {
            return nullptr;
        }
        jobjectArray result = env->NewObjectArray(
            static_cast<jsize>(scores.size()), word_class, nullptr);
        if (result == nullptr) {
            return nullptr;
        }
        for (std::size_t index = 0; index < scores.size(); ++index) {
            jobject word = make_native_word(
                env, word_class, constructor, scores[index]);
            if (word == nullptr) {
                return nullptr;
            }
            env->SetObjectArrayElement(result, static_cast<jsize>(index), word);
            env->DeleteLocalRef(word);
        }
        return result;
    } catch (const std::exception& error) {
        throw_java(env, error.what());
        return nullptr;
    }
}

JNIEXPORT jobject JNICALL
Java_helium314_keyboard_model_EnglishModel_nativeDecodeWord(
    JNIEnv* env,
    jobject,
    jlong handle,
    jintArray token_ids) {
    try {
        const std::vector<int> ids = from_int_array(env, token_ids);
        const std::string text = from_handle(handle)->decode_word(ids);
        jclass word_class = env->FindClass("helium314/keyboard/model/NativeWord");
        if (word_class == nullptr) {
            return nullptr;
        }
        jmethodID constructor = env->GetMethodID(word_class, "<init>", "([BD)V");
        if (constructor == nullptr) {
            return nullptr;
        }
        WordScore score;
        score.word = text;
        return make_native_word(env, word_class, constructor, score);
    } catch (const std::exception& error) {
        throw_java(env, error.what());
        return nullptr;
    }
}

JNIEXPORT jlong JNICALL
Java_helium314_keyboard_model_EnglishModel_nativeFedPositions(
    JNIEnv* env, jobject, jlong handle) {
    try {
        return static_cast<jlong>(from_handle(handle)->fed_positions());
    } catch (const std::exception& error) {
        throw_java(env, error.what());
        return 0;
    }
}

JNIEXPORT void JNICALL
Java_helium314_keyboard_model_EnglishModel_nativeCancelSearch(
    JNIEnv* env, jobject, jlong handle) {
    try {
        from_handle(handle)->cancel_search();
    } catch (const std::exception& error) {
        throw_java(env, error.what());
    }
}

}  // extern "C"
