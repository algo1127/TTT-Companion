#include <jni.h>
#include <string>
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

class CallbackStreambuf : public std::stringbuf {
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
            std::string s(1, ch);
            sendToken(s);
        }
        return c;
    }

    std::streamsize xsputn(const char* s, std::streamsize n) override {
        if (n > 0) {
            std::string text(s, n);
            sendToken(text);
        }
        return n;
    }

    int sync() override {
        return 0;
    }

private:
    void sendToken(const std::string& text) {
        if (text.empty() || vm_ == nullptr || callbackObj_ == nullptr || onTokenMethod_ == nullptr) return;
        JNIEnv* env = nullptr;
        jint res = vm_->GetEnv(reinterpret_cast<void**>(&env), JNI_VERSION_1_6);
        if (res == JNI_EDETACHED) {
            vm_->AttachCurrentThread(&env, nullptr);
        }
        if (env) {
            jstring jstr = env->NewStringUTF(text.c_str());
            if (jstr) {
                env->CallVoidMethod(callbackObj_, onTokenMethod_, jstr);
                env->DeleteLocalRef(jstr);
            }
        }
    }

    JavaVM* vm_ = nullptr;
    jobject callbackObj_ = nullptr;
    jmethodID onTokenMethod_ = nullptr;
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
Java_com_ttt_companion_llm_MnnEngine_nativeGenerate(JNIEnv *env, jobject thiz, jstring prompt, jobject callback) {
    if (g_llm == nullptr) {
        LOGE("Llm not initialized");
        return;
    }

    const char *p = env->GetStringUTFChars(prompt, nullptr);
    std::string prompt_str(p ? p : "");
    if (p) env->ReleaseStringUTFChars(prompt, p);

    LOGI("Starting MNN response generation for query: %s", prompt_str.c_str());
    try {
        jobject globalCallback = env->NewGlobalRef(callback);
        CallbackStreambuf sbuf(g_vm, globalCallback);
        std::ostream os(&sbuf);

        g_llm->reset();

        // Correct MNN response signature: response(query, ostream*, template_type, max_new_tokens)
        // Parameter 3 is template_type (nullptr for default), Parameter 4 is max_new_tokens (512)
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
