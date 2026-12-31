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
    int n_ctx     = 512;
    int n_batch   = 32;
    int n_threads = 2;
    std::atomic<bool> stop_flag{false};
};

static LlamaState * g_state = nullptr;
static std::string g_last_error;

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
        if (text && std::strlen(text) > 0) {
            g_last_error = text;
        }
    } else if (level == GGML_LOG_LEVEL_INFO) {
        LOGI("%s", text);
    }
}

static void emit_status(JNIEnv * env, jobject callback, jmethodID on_status, const std::string & msg) {
    if (!on_status || !callback) return;
    jstring jmsg = env->NewStringUTF(msg.c_str());
    if (jmsg) {
        env->CallVoidMethod(callback, on_status, jmsg);
        env->DeleteLocalRef(jmsg);
        if (env->ExceptionCheck()) {
            env->ExceptionClear();
        }
    }
}

extern "C" {

JNIEXPORT jstring JNICALL
Java_com_offgridai_app_LlamaEngine_nativeGetLastError(JNIEnv * env, jobject /* thiz */) {
    return env->NewStringUTF(g_last_error.c_str());
}

JNIEXPORT jboolean JNICALL
Java_com_offgridai_app_LlamaEngine_nativeLoadModel(
        JNIEnv * env,
        jobject /* thiz */,
        jstring model_path_j,
        jint n_ctx,
        jint n_threads,
        jint n_batch) {

    free_state();
    g_last_error.clear();

    llama_log_set(android_log_cb, nullptr);
    llama_backend_init();

    const char * model_path = env->GetStringUTFChars(model_path_j, nullptr);
    if (!model_path) {
        g_last_error = "Null model path";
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
        if (g_last_error.empty()) g_last_error = "llama_model_load_from_file returned null";
        LOGE("Failed to load model: %s", g_last_error.c_str());
        return JNI_FALSE;
    }

    llama_context_params cparams = llama_context_default_params();
    cparams.n_ctx = (uint32_t)(n_ctx > 256 ? n_ctx : 512);
    cparams.n_batch = (uint32_t)(n_batch >= 16 ? n_batch : 32);
    cparams.n_ubatch = cparams.n_batch;
    cparams.n_threads = n_threads > 0 ? n_threads : 2;
    cparams.n_threads_batch = cparams.n_threads;
    cparams.no_perf = true;

    llama_context * ctx = llama_init_from_model(model, cparams);
    if (!ctx) {
        if (g_last_error.empty()) g_last_error = "llama_init_from_model returned null (low RAM?)";
        LOGE("Failed to create llama context: %s", g_last_error.c_str());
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

    g_last_error.clear();

    if (!g_state || !g_state->model || !g_state->ctx || !g_state->vocab) {
        g_last_error = "Model not loaded";
        return -1;
    }

    jclass cb_class = env->GetObjectClass(callback);
    jmethodID on_token = env->GetMethodID(cb_class, "onToken", "(Ljava/lang/String;)V");
    jmethodID on_status = env->GetMethodID(cb_class, "onStatus", "(Ljava/lang/String;)V");
    if (env->ExceptionCheck()) {
        env->ExceptionClear();
        on_status = nullptr;
    }

    g_state->stop_flag.store(false);
    llama_kv_cache_clear(g_state->ctx);

    const char * prompt_c = env->GetStringUTFChars(prompt_j, nullptr);
    if (!prompt_c) {
        g_last_error = "Null prompt";
        return -2;
    }
    std::string prompt(prompt_c);
    env->ReleaseStringUTFChars(prompt_j, prompt_c);

    // Tokenize prompt: avoid injecting a stray BOS token when prompt already uses ChatML <|im_start|>
    const bool add_bos = (prompt.rfind("<|im_start|>", 0) != 0);
    const int n_prompt_max = (int)prompt.size() + 64;
    std::vector<llama_token> tokens(n_prompt_max);
    int n_tokens = llama_tokenize(
            g_state->vocab,
            prompt.c_str(),
            (int32_t)prompt.size(),
            tokens.data(),
            (int32_t)tokens.size(),
            add_bos,
            true
    );

    if (n_tokens < 0) {
        tokens.resize(-n_tokens);
        n_tokens = llama_tokenize(
                g_state->vocab,
                prompt.c_str(),
                (int32_t)prompt.size(),
                tokens.data(),
                (int32_t)tokens.size(),
                add_bos,
                true
        );
    }

    if (n_tokens <= 0) {
        g_last_error = "Tokenization failed";
        LOGE("%s", g_last_error.c_str());
        return -3;
    }
    tokens.resize(n_tokens);

    // Trim oldest middle conversation tokens while preserving the system prompt prefix
    const int max_prompt_tokens = g_state->n_ctx - 64;
    if ((int)tokens.size() > max_prompt_tokens && max_prompt_tokens > 48) {
        int keep_prefix = 0;
        size_t sys_end = prompt.find("<|im_end|>\n");
        if (sys_end != std::string::npos) {
            std::string sys_part = prompt.substr(0, sys_end + 11);
            std::vector<llama_token> sys_toks(sys_part.size() + 16);
            int n_sys = llama_tokenize(
                    g_state->vocab,
                    sys_part.c_str(),
                    (int32_t)sys_part.size(),
                    sys_toks.data(),
                    (int32_t)sys_toks.size(),
                    add_bos,
                    true
            );
            if (n_sys > 0 && n_sys < max_prompt_tokens - 32) {
                keep_prefix = n_sys;
            }
        }
        int excess = (int)tokens.size() - max_prompt_tokens;
        if (keep_prefix > 0 && keep_prefix + excess < (int)tokens.size()) {
            tokens.erase(tokens.begin() + keep_prefix, tokens.begin() + keep_prefix + excess);
        } else {
            tokens.erase(tokens.begin(), tokens.begin() + excess);
        }
        n_tokens = (int)tokens.size();
    }

    // Evaluate prompt in chunks of n_batch with live progress updates
    llama_batch batch = llama_batch_init(g_state->n_batch, 0, 1);
    int n_pos = 0;

    int total_chunks = (n_tokens + g_state->n_batch - 1) / g_state->n_batch;
    int chunk_idx = 0;

    for (int i = 0; i < n_tokens; i += g_state->n_batch) {
        if (g_state->stop_flag.load()) {
            llama_batch_free(batch);
            return 0;
        }
        chunk_idx++;
        int pct = (chunk_idx * 100) / (total_chunks > 0 ? total_chunks : 1);
        if (pct > 99) pct = 99;
        emit_status(env, callback, on_status,
                "Thinking… " + std::to_string(pct) + "%");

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

        int rc = llama_decode(g_state->ctx, batch);
        if (rc != 0) {
            g_last_error = "llama_decode prefill failed (code " + std::to_string(rc) + ")";
            LOGE("%s", g_last_error.c_str());
            llama_batch_free(batch);
            return -4;
        }
        n_pos += chunk;
    }

    emit_status(env, callback, on_status, "Generating...");

    // Natural conversation sampler chain (penalties -> top_k -> min_p -> top_p -> temp -> dist)
    llama_sampler_chain_params sparams = llama_sampler_chain_default_params();
    llama_sampler * smpl = llama_sampler_chain_init(sparams);
    if (repeat_penalty > 1.0f) {
        llama_sampler_chain_add(smpl, llama_sampler_init_penalties(64, repeat_penalty, 0.0f, 0.0f));
    }
    if (top_k > 0) {
        llama_sampler_chain_add(smpl, llama_sampler_init_top_k(top_k));
    }
    llama_sampler_chain_add(smpl, llama_sampler_init_min_p(0.05f, 1));
    if (top_p > 0.0f && top_p < 1.0f) {
        llama_sampler_chain_add(smpl, llama_sampler_init_top_p(top_p, 1));
    }
    if (temperature <= 0.0f) {
        llama_sampler_chain_add(smpl, llama_sampler_init_greedy());
    } else {
        llama_sampler_chain_add(smpl, llama_sampler_init_temp(temperature));
        llama_sampler_chain_add(smpl, llama_sampler_init_dist(LLAMA_DEFAULT_SEED));
    }

    int generated = 0;
    const int hard_limit = max_tokens + 80;
    std::string pending_utf8;
    std::string stop_check;

    while (generated < hard_limit && n_pos < g_state->n_ctx) {
        if (g_state->stop_flag.load()) {
            break;
        }

        llama_token tok = llama_sampler_sample(smpl, g_state->ctx, -1);
        llama_sampler_accept(smpl, tok);

        if (llama_vocab_is_eog(g_state->vocab, tok)) {
            break;
        }

        bool hit_sentence_end = false;
        char piece[128];
        int len = llama_token_to_piece(g_state->vocab, tok, piece, sizeof(piece) - 1, 0, true);
        if (len > 0) {
            piece[len] = '\0';
            std::string chunk(piece, len);

            // Stop immediately if model emits ChatML turn delimiters without leaking them into UI
            stop_check += chunk;
            if (stop_check.find("<|im_end|>") != std::string::npos ||
                stop_check.find("<|im_start|>") != std::string::npos ||
                stop_check.find("<|endoftext|>") != std::string::npos) {
                break;
            }
            if (stop_check.size() > 32) {
                stop_check = stop_check.substr(stop_check.size() - 32);
            }

            // Also skip stray control-tag pieces cleanly
            if (chunk == "<|im_end|>" || chunk == "<|im_start|>" || chunk == "<|endoftext|>") {
                break;
            }

            if (generated >= max_tokens) {
                for (char ch : chunk) {
                    if (ch == '.' || ch == '!' || ch == '?' || ch == '\n') {
                        hit_sentence_end = true;
                        break;
                    }
                }
            }

            pending_utf8 += chunk;
            size_t valid_len = pending_utf8.size();
            while (valid_len > 0) {
                unsigned char c = (unsigned char)pending_utf8[valid_len - 1];
                if ((c & 0x80) == 0) break;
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
                    if (env->ExceptionCheck()) {
                        env->ExceptionClear();
                    }
                }
            }
        }

        n_pos++;
        generated++;
        if (hit_sentence_end) {
            break;
        }

        batch.n_tokens = 1;
        batch.token[0]     = tok;
        batch.pos[0]       = n_pos - 1;
        batch.n_seq_id[0]  = 1;
        batch.seq_id[0][0] = 0;
        batch.logits[0]    = 1;

        int rc = llama_decode(g_state->ctx, batch);
        if (rc != 0) {
            g_last_error = "llama_decode step failed (code " + std::to_string(rc) + ")";
            LOGE("%s", g_last_error.c_str());
            break;
        }
    }

    llama_sampler_free(smpl);
    llama_batch_free(batch);
    return generated;
}

} // extern "C"
