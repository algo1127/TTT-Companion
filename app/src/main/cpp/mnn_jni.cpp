#include <jni.h>
#include <string>
#include <vector>
#include <utility>
#include <sstream>
#include <streambuf>
#include <android/log.h>

#define TAG "MnnJni"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, TAG, __VA_ARGS__)

namespace MNN {
    namespace Transformer {
        class Llm {
        public:
            static Llm* createLLM(const std::string& config_path);
            static void destroy(Llm* llm);
            void load();
            void response(const std::string& user_content, std::ostream* os = nullptr, const char* template_type = nullptr, int max_new_tokens = -1);
            void response(const std::vector<std::pair<std::string, std::string>>& history, std::ostream* os = nullptr, const char* end_with = nullptr, int max_new_tokens = -1);
            void stoped();
            void reset();
        };
    }
}

static MNN::Transformer::Llm* g_llm = nullptr;
static JavaVM* g_vm = nullptr;

JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM* vm, void* reserved) {
    g_vm = vm;
    return JNI_VERSION_1_6;
}

std::string sanitizeUtf8(const std::string& str) {
    std::string result;
    size_t i = 0;
    size_t n = str.length();
    while (i < n) {
        unsigned char c = str[i];
        size_t rem = n - i;
        if (c < 0x80) {
            result.push_back(c);
            i++;
        } else if ((c & 0xE0) == 0xC0) {
            if (rem >= 2 && (static_cast<unsigned char>(str[i+1]) & 0xC0) == 0x80) {
                result.append(str, i, 2);
                i += 2;
            } else {
                result.append("\xEF\xBF\xBD");
                i++;
            }
        } else if ((c & 0xF0) == 0xE0) {
            if (rem >= 3 &&
                (static_cast<unsigned char>(str[i+1]) & 0xC0) == 0x80 &&
                (static_cast<unsigned char>(str[i+2]) & 0xC0) == 0x80) {
                result.append(str, i, 3);
                i += 3;
            } else {
                result.append("\xEF\xBF\xBD");
                i++;
            }
        } else if ((c & 0xF8) == 0xF0) {
            if (rem >= 4 &&
                (static_cast<unsigned char>(str[i+1]) & 0xC0) == 0x80 &&
                (static_cast<unsigned char>(str[i+2]) & 0xC0) == 0x80 &&
                (static_cast<unsigned char>(str[i+3]) & 0xC0) == 0x80) {
                result.append(str, i, 4);
                i += 4;
            } else {
                result.append("\xEF\xBF\xBD");
                i++;
            }
        } else {
            result.append("\xEF\xBF\xBD");
            i++;
        }
    }
    return result;
}

class CallbackStreambuf : public std::streambuf {
public:
    CallbackStreambuf(JavaVM* vm, jobject callbackObj) : vm_(vm), callbackObj_(callbackObj) {
        if (vm_ && callbackObj_) {
            JNIEnv* env = nullptr;
            jint res = vm_->GetEnv(reinterpret_cast<void**>(&env), JNI_VERSION_1_6);
            if (res == JNI_EDETACHED) {
                vm_->AttachCurrentThread(&env, nullptr);
            }
            if (env) {
                jclass cls = env->GetObjectClass(callbackObj_);
                onTokenMethod_ = env->GetMethodID(cls, "onToken", "(Ljava/lang/String;)V");
            }
        }
    }

    ~CallbackStreambuf() override {
        sync();
        if (vm_ && callbackObj_) {
            JNIEnv* env = nullptr;
            jint res = vm_->GetEnv(reinterpret_cast<void**>(&env), JNI_VERSION_1_6);
            if (res == JNI_EDETACHED) {
                vm_->AttachCurrentThread(&env, nullptr);
            }
            if (env) {
                env->DeleteGlobalRef(callbackObj_);
            }
        }
    }

protected:
    int overflow(int c) override {
        if (c != EOF) {
            char ch = static_cast<char>(c);
            pending_bytes_.push_back(ch);
            checkAndSend();
        }
        return c;
    }

    std::streamsize xsputn(const char* s, std::streamsize n) override {
        if (n > 0) {
            pending_bytes_.append(s, n);
            checkAndSend();
        }
        return n;
    }

    int sync() override {
        flushBuffer();
        return 0;
    }

private:
    void checkAndSend() {
        if (pending_bytes_.empty()) return;

        size_t len = pending_bytes_.length();
        size_t valid_len = len;

        // Ensure we never split a multi-byte UTF-8 character across NewStringUTF calls
        size_t i = len;
        while (i > 0 && (static_cast<unsigned char>(pending_bytes_[i - 1]) & 0xC0) == 0x80) {
            i--;
        }
        if (i > 0) {
            unsigned char lead = static_cast<unsigned char>(pending_bytes_[i - 1]);
            size_t expected_bytes = 1;
            if ((lead & 0xE0) == 0xC0) expected_bytes = 2;
            else if ((lead & 0xF0) == 0xE0) expected_bytes = 3;
            else if ((lead & 0xF8) == 0xF0) expected_bytes = 4;

            size_t actual_bytes = len - (i - 1);
            if (actual_bytes < expected_bytes) {
                valid_len = i - 1;
            }
        }

        if (valid_len > 0) {
            std::string chunk = pending_bytes_.substr(0, valid_len);
            pending_bytes_.erase(0, valid_len);
            sendToken(chunk);
        }
    }

    void flushBuffer() {
        if (!pending_bytes_.empty()) {
            std::string chunk = pending_bytes_;
            pending_bytes_.clear();
            sendToken(chunk);
        }
    }

    void sendToken(const std::string& text) {
        if (text.empty() || vm_ == nullptr || callbackObj_ == nullptr || onTokenMethod_ == nullptr) return;
        std::string clean_text = sanitizeUtf8(text);
        if (clean_text.empty()) return;

        JNIEnv* env = nullptr;
        jint res = vm_->GetEnv(reinterpret_cast<void**>(&env), JNI_VERSION_1_6);
        if (res == JNI_EDETACHED) {
            vm_->AttachCurrentThread(&env, nullptr);
        }
        if (env) {
            jstring jstr = env->NewStringUTF(clean_text.c_str());
            if (jstr) {
                env->CallVoidMethod(callbackObj_, onTokenMethod_, jstr);
                env->DeleteLocalRef(jstr);
            }
        }
    }

    JavaVM* vm_ = nullptr;
    jobject callbackObj_ = nullptr;
    jmethodID onTokenMethod_ = nullptr;
    std::string pending_bytes_;
};

extern "C" {

JNIEXPORT jboolean JNICALL
Java_com_ttt_companion_llm_MnnEngine_nativeInit(JNIEnv *env, jobject thiz, jstring model_path, jint context_size) {
    const char *path = env->GetStringUTFChars(model_path, nullptr);
    std::string path_str(path ? path : "");
    if (path) env->ReleaseStringUTFChars(model_path, path);

    LOGI("Initializing MNN Llm from config path: %s", path_str.c_str());

    if (g_llm != nullptr) {
        MNN::Transformer::Llm::destroy(g_llm);
        g_llm = nullptr;
    }

    try {
        g_llm = MNN::Transformer::Llm::createLLM(path_str);
        if (g_llm != nullptr) {
            LOGI("Loading MNN Llm weights and configuration...");
            g_llm->load();
            LOGI("MNN Llm model loaded successfully!");
        } else {
            LOGE("createLLM returned null for path: %s", path_str.c_str());
        }
    } catch (const std::exception& e) {
        LOGE("Exception creating/loading Llm: %s", e.what());
        return JNI_FALSE;
    } catch (...) {
        LOGE("Unknown exception creating/loading Llm");
        return JNI_FALSE;
    }

    return g_llm != nullptr ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_com_ttt_companion_llm_MnnEngine_nativeReset(JNIEnv *env, jobject thiz) {
    if (g_llm != nullptr) {
        try {
            g_llm->reset();
            LOGI("Reset MNN Llm KV cache");
        } catch (...) {}
    }
}

JNIEXPORT void JNICALL
Java_com_ttt_companion_llm_MnnEngine_nativeGenerate(JNIEnv *env, jobject thiz, jstring prompt, jobject callback) {
    if (g_llm == nullptr) {
        LOGE("Llm not initialized");
        return;
    }

    const char *p = env->GetStringUTFChars(prompt, nullptr);
    std::string prompt_str(p ? p : "");
    if (p) env->ReleaseStringUTFChars(prompt, p);

    LOGI("Starting MNN response generation for query length: %zu", prompt_str.length());
    try {
        jobject globalCallback = env->NewGlobalRef(callback);
        CallbackStreambuf sbuf(g_vm, globalCallback);
        std::ostream os(&sbuf);

        // KV cache preserved across turns; call nativeReset() if new conversation needed
        g_llm->response(prompt_str, &os, nullptr, 512);
    } catch (const std::exception& e) {
        LOGE("Exception during MNN response: %s", e.what());
    } catch (...) {
        LOGE("Unknown exception during MNN response");
    }
    LOGI("MNN response generation finished.");
}

JNIEXPORT void JNICALL
Java_com_ttt_companion_llm_MnnEngine_nativeStop(JNIEnv *env, jobject thiz) {
    if (g_llm != nullptr) {
        try {
            g_llm->stoped();
        } catch (...) {}
    }
}

JNIEXPORT void JNICALL
Java_com_ttt_companion_llm_MnnEngine_nativeRelease(JNIEnv *env, jobject thiz) {
    if (g_llm != nullptr) {
        try {
            MNN::Transformer::Llm::destroy(g_llm);
        } catch (...) {}
        g_llm = nullptr;
        LOGI("Released MNN Llm instance");
    }
}

}
