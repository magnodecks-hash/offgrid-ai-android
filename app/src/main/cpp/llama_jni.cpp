#include <jni.h>
#include <android/log.h>
#include <atomic>
#include <cstring>
#include <string>
#include <vector>

#include "llama.h"

#define LOG_TAG "OffGridAI"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO,  LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

struct LlamaState {
    llama_model   * model   = nullptr;
    llama_context * ctx     = nullptr;
    const llama_vocab * vocab = nullptr;
    int n_ctx     = 1024;
    int n_batch   = 128;
    int n_threads = 2;
    std::atomic<bool> stop_flag{false};
};

static LlamaState * g_state = nullptr;

static void free_state() {
    if (!g_state) return;
    if (g_state->ctx) {
        llama_free(g_state->ctx);
        g_state->ctx = nullptr;
    }
    if (g_state->model) {
        llama_model_free(g_state->model);
        g_state->model = nullptr;
    }
    delete g_state;
    g_state = nullptr;
}

static void android_log_cb(enum ggml_log_level level, const char * text, void * user_data) {
    (void) user_data;
    if (level == GGML_LOG_LEVEL_ERROR) {
        LOGE("%s", text);
    } else if (level == GGML_LOG_LEVEL_INFO) {
        LOGI("%s", text);
    }
}

extern "C" {

JNIEXPORT jboolean JNICALL
Java_com_offgridai_app_LlamaEngine_nativeLoadModel(
        JNIEnv * env,
        jobject /* thiz */,
        jstring model_path_j,
        jint n_ctx,
        jint n_threads,
        jint n_batch) {

    free_state();

    llama_log_set(android_log_cb, nullptr);
    llama_backend_init();

    const char * model_path = env->GetStringUTFChars(model_path_j, nullptr);
    if (!model_path) {
        return JNI_FALSE;
    }

    LOGI("Loading GGUF model: %s (ctx=%d, threads=%d, batch=%d)",
         model_path, n_ctx, n_threads, n_batch);

    llama_model_params mparams = llama_model_default_params();
    mparams.use_mmap = true;
    mparams.use_mlock = false;
    mparams.n_gpu_layers = 0;

    llama_model * model = llama_model_load_from_file(model_path, mparams);
    env->ReleaseStringUTFChars(model_path_j, model_path);

    if (!model) {
        LOGE("Failed to load model");
        return JNI_FALSE;
    }

    llama_context_params cparams = llama_context_default_params();
    cparams.n_ctx = (uint32_t)(n_ctx > 256 ? n_ctx : 1024);
    cparams.n_batch = (uint32_t)(n_batch > 32 ? n_batch : 128);
    cparams.n_threads = n_threads > 0 ? n_threads : 2;
    cparams.n_threads_batch = cparams.n_threads;

    llama_context * ctx = llama_init_from_model(model, cparams);
    if (!ctx) {
        LOGE("Failed to create llama context");
        llama_model_free(model);
        return JNI_FALSE;
    }

    g_state = new LlamaState();
    g_state->model = model;
    g_state->ctx = ctx;
    g_state->vocab = llama_model_get_vocab(model);
    g_state->n_ctx = (int)cparams.n_ctx;
    g_state->n_batch = (int)cparams.n_batch;
    g_state->n_threads = cparams.n_threads;
    g_state->stop_flag.store(false);

    LOGI("Model loaded successfully.");
    return JNI_TRUE;
}

JNIEXPORT void JNICALL
Java_com_offgridai_app_LlamaEngine_nativeUnload(JNIEnv * /* env */, jobject /* thiz */) {
    free_state();
}

JNIEXPORT void JNICALL
Java_com_offgridai_app_LlamaEngine_nativeStop(JNIEnv * /* env */, jobject /* thiz */) {
    if (g_state) {
        g_state->stop_flag.store(true);
    }
}

JNIEXPORT jboolean JNICALL
Java_com_offgridai_app_LlamaEngine_nativeIsLoaded(JNIEnv * /* env */, jobject /* thiz */) {
    return (g_state && g_state->model && g_state->ctx) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jstring JNICALL
Java_com_offgridai_app_LlamaEngine_nativeGetModelDescription(JNIEnv * env, jobject /* thiz */) {
    if (!g_state || !g_state->model) {
        return env->NewStringUTF("No model loaded");
    }
    char buf[256];
    std::memset(buf, 0, sizeof(buf));
    llama_model_desc(g_state->model, buf, sizeof(buf) - 1);
    return env->NewStringUTF(buf);
}

JNIEXPORT jint JNICALL
Java_com_offgridai_app_LlamaEngine_nativeGenerate(
        JNIEnv * env,
        jobject /* thiz */,
        jstring prompt_j,
        jint max_tokens,
        jfloat temperature,
        jfloat top_p,
        jint top_k,
        jfloat repeat_penalty,
        jobject callback) {

    if (!g_state || !g_state->model || !g_state->ctx || !g_state->vocab) {
        return -1;
    }

    g_state->stop_flag.store(false);

    // Clear KV cache for clean, predictable low-RAM prompt evaluation
    llama_kv_cache_clear(g_state->ctx);

    const char * prompt_c = env->GetStringUTFChars(prompt_j, nullptr);
    if (!prompt_c) return -2;
    std::string prompt(prompt_c);
    env->ReleaseStringUTFChars(prompt_j, prompt_c);

    // Tokenize prompt
    const int n_prompt_max = (int)prompt.size() + 64;
    std::vector<llama_token> tokens(n_prompt_max);
    int n_tokens = llama_tokenize(
            g_state->vocab,
            prompt.c_str(),
            (int32_t)prompt.size(),
            tokens.data(),
            (int32_t)tokens.size(),
            true,   // add_special
            true    // parse_special (so <|im_start|> / <|im_end|> work properly!)
    );

    if (n_tokens < 0) {
        tokens.resize(-n_tokens);
        n_tokens = llama_tokenize(
                g_state->vocab,
                prompt.c_str(),
                (int32_t)prompt.size(),
                tokens.data(),
                (int32_t)tokens.size(),
                true,
                true
        );
    }

    if (n_tokens <= 0) {
        LOGE("Tokenization failed");
        return -3;
    }
    tokens.resize(n_tokens);

    // Trim oldest prompt tokens if prompt exceeds context window
    const int max_prompt_tokens = g_state->n_ctx - 64;
    if ((int)tokens.size() > max_prompt_tokens && max_prompt_tokens > 32) {
        tokens.erase(tokens.begin(), tokens.begin() + (tokens.size() - max_prompt_tokens));
        n_tokens = (int)tokens.size();
    }

    // Evaluate prompt in chunks of n_batch to stay safe on low-RAM Android 4.x devices
    llama_batch batch = llama_batch_init(g_state->n_batch, 0, 1);
    int n_pos = 0;

    for (int i = 0; i < n_tokens; i += g_state->n_batch) {
        if (g_state->stop_flag.load()) {
            llama_batch_free(batch);
            return 0;
        }
        int chunk = n_tokens - i;
        if (chunk > g_state->n_batch) chunk = g_state->n_batch;

        batch.n_tokens = chunk;
        for (int j = 0; j < chunk; ++j) {
            batch.token[j]     = tokens[i + j];
            batch.pos[j]       = n_pos + j;
            batch.n_seq_id[j]  = 1;
            batch.seq_id[j][0] = 0;
            batch.logits[j]    = (i + j == n_tokens - 1) ? 1 : 0;
        }

        if (llama_decode(g_state->ctx, batch) != 0) {
            LOGE("llama_decode failed during prompt prefill");
            llama_batch_free(batch);
            return -4;
        }
        n_pos += chunk;
    }

    // Sampler chain
    llama_sampler_chain_params sparams = llama_sampler_chain_default_params();
    llama_sampler * smpl = llama_sampler_chain_init(sparams);
    if (repeat_penalty > 1.0f) {
        llama_sampler_chain_add(smpl, llama_sampler_init_penalties(64, repeat_penalty, 0.0f, 0.0f));
    }
    if (top_k > 0) {
        llama_sampler_chain_add(smpl, llama_sampler_init_top_k(top_k));
    }
    if (top_p > 0.0f && top_p < 1.0f) {
        llama_sampler_chain_add(smpl, llama_sampler_init_top_p(top_p, 1));
    }
    if (temperature <= 0.0f) {
        llama_sampler_chain_add(smpl, llama_sampler_init_greedy());
    } else {
        llama_sampler_chain_add(smpl, llama_sampler_init_temp(temperature));
        llama_sampler_chain_add(smpl, llama_sampler_init_dist(LLAMA_DEFAULT_SEED));
    }

    jclass cb_class = env->GetObjectClass(callback);
    jmethodID on_token = env->GetMethodID(cb_class, "onToken", "(Ljava/lang/String;)V");

    int generated = 0;
    std::string pending_utf8;
    std::string stop_check;

    while (generated < max_tokens && n_pos < g_state->n_ctx) {
        if (g_state->stop_flag.load()) {
            break;
        }

        llama_token tok = llama_sampler_sample(smpl, g_state->ctx, -1);
        llama_sampler_accept(smpl, tok);

        if (llama_vocab_is_eog(g_state->vocab, tok)) {
            break;
        }

        char piece[128];
        int len = llama_token_to_piece(g_state->vocab, tok, piece, sizeof(piece) - 1, 0, true);
        if (len > 0) {
            piece[len] = '\0';
            std::string chunk(piece, len);

            // Detect ChatML end marker even if tokenizer emits it as text
            stop_check += chunk;
            if (stop_check.find("<|im_end|>") != std::string::npos ||
                stop_check.find("<|endoftext|>") != std::string::npos) {
                break;
            }
            if (stop_check.size() > 32) {
                stop_check = stop_check.substr(stop_check.size() - 32);
            }

            // Emit only valid UTF-8 chunks to JNI NewStringUTF (prevents Android 4.x ART/Dalvik crashes on split multi-byte chars)
            pending_utf8 += chunk;
            size_t valid_len = pending_utf8.size();
            while (valid_len > 0) {
                unsigned char c = (unsigned char)pending_utf8[valid_len - 1];
                if ((c & 0x80) == 0) break; // ASCII
                // Walk back past continuation bytes to check if final sequence is incomplete
                size_t start = valid_len - 1;
                while (start > 0 && ((unsigned char)pending_utf8[start] & 0xC0) == 0x80) {
                    start--;
                }
                unsigned char lead = (unsigned char)pending_utf8[start];
                size_t needed = 1;
                if ((lead & 0xE0) == 0xC0) needed = 2;
                else if ((lead & 0xF0) == 0xE0) needed = 3;
                else if ((lead & 0xF8) == 0xF0) needed = 4;
                if (pending_utf8.size() - start < needed) {
                    valid_len = start;
                }
                break;
            }

            if (valid_len > 0 && on_token) {
                std::string to_emit = pending_utf8.substr(0, valid_len);
                pending_utf8.erase(0, valid_len);
                jstring jtok = env->NewStringUTF(to_emit.c_str());
                if (jtok) {
                    env->CallVoidMethod(callback, on_token, jtok);
                    env->DeleteLocalRef(jtok);
                }
            }
        }

        // Feed next token
        batch.n_tokens = 1;
        batch.token[0]     = tok;
        batch.pos[0]       = n_pos;
        batch.n_seq_id[0]  = 1;
        batch.seq_id[0][0] = 0;
        batch.logits[0]    = 1;

        if (llama_decode(g_state->ctx, batch) != 0) {
            LOGE("llama_decode failed during generation");
            break;
        }
        n_pos++;
        generated++;
    }

    llama_sampler_free(smpl);
    llama_batch_free(batch);
    return generated;
}

} // extern "C"
