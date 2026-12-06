// JNI mínimo sobre llama.cpp (b13019). Un solo modelo y un solo contexto; reutiliza el KV-cache del prefijo común entre llamadas.
// Texto siempre como bytes UTF-8 (jbyteArray): NewStringUTF/GetStringUTFChars usan "UTF-8 modificado" y rompen con emojis.
#include <jni.h>
#include <android/log.h>
#include <algorithm>
#include <thread>
#include <chrono>
#include <atomic>
#include <mutex>
#include <string>
#include <vector>
#include "llama.h"
#include "ggml-backend.h"

#define TAG "Storia"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, TAG, __VA_ARGS__)

namespace {
llama_model *g_model = nullptr;
llama_context *g_ctx = nullptr;
const llama_vocab *g_vocab = nullptr;
std::vector<llama_token> g_cached;          // tokens que están en el KV-cache (secuencia 0)
std::atomic<bool> g_cancel{false};
std::mutex g_mu;
bool g_backends = false;

std::string toStr(JNIEnv *env, jbyteArray a) {
    if (!a) return {};
    jsize n = env->GetArrayLength(a);
    std::string s((size_t) n, '\0');
    env->GetByteArrayRegion(a, 0, n, reinterpret_cast<jbyte *>(&s[0]));
    return s;
}

jbyteArray toBytes(JNIEnv *env, const std::string &s) {
    jbyteArray r = env->NewByteArray((jsize) s.size());
    env->SetByteArrayRegion(r, 0, (jsize) s.size(), reinterpret_cast<const jbyte *>(s.data()));
    return r;
}

// Longitud del mayor prefijo de [s] que termina en un carácter UTF-8 completo.
size_t completeUtf8(const std::string &s) {
    size_t n = s.size();
    if (n == 0) return 0;
    size_t i = n;
    int back = 0;
    while (i > 0 && back < 4 && (static_cast<unsigned char>(s[i - 1]) & 0xC0) == 0x80) { i--; back++; }
    if (i == 0) return n;
    unsigned char lead = static_cast<unsigned char>(s[i - 1]);
    size_t need = lead < 0x80 ? 1 : (lead >> 5) == 0x6 ? 2 : (lead >> 4) == 0xE ? 3 : (lead >> 3) == 0x1E ? 4 : 1;
    size_t have = n - (i - 1);
    return have >= need ? n : i - 1;
}

bool abortCb(void *) { return g_cancel.load(); }

void freeAll() {
    if (g_ctx) { llama_free(g_ctx); g_ctx = nullptr; }
    if (g_model) { llama_model_free(g_model); g_model = nullptr; }
    g_vocab = nullptr;
    g_cached.clear();
}
}  // namespace

extern "C" {

// Carga el modelo (si es un GGUF partido, la ruta del primer trozo). Devuelve "" si todo va bien o el motivo del fallo.
JNIEXPORT jstring JNICALL
Java_com_dskmusic_storia_llm_Llm_nativeLoad(JNIEnv *env, jobject, jstring path, jint nCtx, jint nThreads, jstring libDir) {
    std::lock_guard<std::mutex> lk(g_mu);
    freeAll();
    const char *p = env->GetStringUTFChars(path, nullptr);
    const char *d = env->GetStringUTFChars(libDir, nullptr);
    std::string pp = p, dd = d;
    env->ReleaseStringUTFChars(path, p);
    env->ReleaseStringUTFChars(libDir, d);
    if (!g_backends) {
        ggml_backend_load_all_from_path(dd.c_str());   // variantes de CPU (armv8.0 … armv9.2) cargadas según el móvil
        llama_backend_init();
        g_backends = true;
    }
    llama_model_params mp = llama_model_default_params();
    mp.n_gpu_layers = 0;
    g_model = llama_model_load_from_file(pp.c_str(), mp);
    if (!g_model) return env->NewStringUTF("No se pudo cargar el modelo");
    g_vocab = llama_model_get_vocab(g_model);
    llama_context_params cp = llama_context_default_params();
    cp.n_ctx = (uint32_t) nCtx;
    cp.n_batch = 256;
    cp.n_ubatch = 256;
    cp.n_threads = nThreads;
    cp.n_threads_batch = nThreads;   // con 8 hilos el prompt iba +14 % en reposo, pero con el móvil cargado las esperas entre hilos lo empeoran
    cp.abort_callback = abortCb;
    g_ctx = llama_init_from_model(g_model, cp);
    if (!g_ctx) { freeAll(); return env->NewStringUTF("No hay memoria para el contexto"); }
    LOGI("llm loaded n_ctx=%d threads=%d", nCtx, nThreads);
    return env->NewStringUTF("");
}

JNIEXPORT void JNICALL Java_com_dskmusic_storia_llm_Llm_nativeFree(JNIEnv *, jobject) {
    g_cancel = true;                       // si hay una generación en curso, corta
    std::lock_guard<std::mutex> lk(g_mu);
    freeAll();
    g_cancel = false;
}

JNIEXPORT void JNICALL Java_com_dskmusic_storia_llm_Llm_nativeCancel(JNIEnv *, jobject) { g_cancel = true; }

JNIEXPORT void JNICALL Java_com_dskmusic_storia_llm_Llm_nativeResetCache(JNIEnv *, jobject) {
    std::lock_guard<std::mutex> lk(g_mu);
    if (g_ctx) llama_memory_clear(llama_get_memory(g_ctx), true);
    g_cached.clear();
}

JNIEXPORT jint JNICALL Java_com_dskmusic_storia_llm_Llm_nativeCount(JNIEnv *env, jobject, jbyteArray text) {
    std::lock_guard<std::mutex> lk(g_mu);
    if (!g_vocab) return -1;
    std::string s = toStr(env, text);
    int n = -llama_tokenize(g_vocab, s.c_str(), (int32_t) s.size(), nullptr, 0, false, true);
    return n < 0 ? 0 : n;
}

// Genera a partir de [prompt] (ya con la plantilla de chat aplicada). [cb] es un Llm.Sink: fun onText(b: ByteArray): Boolean (false = parar).
// Devuelve el texto generado (UTF-8) o null si falló; "" si se canceló sin texto.
JNIEXPORT jbyteArray JNICALL
Java_com_dskmusic_storia_llm_Llm_nativeGenerate(JNIEnv *env, jobject, jbyteArray prompt, jbyteArray grammar, jint maxTokens,
                                                  jfloat temp, jfloat topP, jfloat repeat, jint seed, jobject cb) {
    std::lock_guard<std::mutex> lk(g_mu);
    if (!g_ctx) return nullptr;
    g_cancel = false;
    jclass cls = env->GetObjectClass(cb);
    jmethodID onText = env->GetMethodID(cls, "onText", "([B)Z");
    std::string ptxt = toStr(env, prompt), gram = toStr(env, grammar);

    // --- tokenizar y reutilizar el prefijo común del KV-cache ---
    int32_t cap = (int32_t) ptxt.size() + 16;
    std::vector<llama_token> toks((size_t) cap);
    int32_t n = llama_tokenize(g_vocab, ptxt.c_str(), (int32_t) ptxt.size(), toks.data(), cap, false, true);
    if (n < 0) { toks.resize((size_t) -n); n = llama_tokenize(g_vocab, ptxt.c_str(), (int32_t) ptxt.size(), toks.data(), -n, false, true); }
    if (n <= 0) return nullptr;
    toks.resize((size_t) n);
    const uint32_t nCtx = llama_n_ctx(g_ctx);
    if ((uint32_t) n + (uint32_t) maxTokens > nCtx) {
        LOGE("prompt demasiado largo: %d + %d > %u", n, (int) maxTokens, nCtx);
        return nullptr;
    }
    size_t common = 0;
    while (common < g_cached.size() && common < toks.size() - 1 && g_cached[common] == toks[common]) common++;   // al menos 1 token nuevo
    llama_memory_t mem = llama_get_memory(g_ctx);
    if (!llama_memory_seq_rm(mem, 0, (llama_pos) common, -1)) { llama_memory_clear(mem, true); common = 0; }
    g_cached.resize(common);

    auto tNow = []() { return std::chrono::duration<double>(std::chrono::steady_clock::now().time_since_epoch()).count(); };
    const double t0 = tNow();
    const size_t newToks = toks.size() - common;
    const size_t chunk = 64;   // trozos pequeños para poder cancelar a mitad de la lectura del prompt
    for (size_t i = common; i < toks.size(); i += chunk) {
        if (g_cancel) { g_cached.clear(); llama_memory_clear(mem, true); return toBytes(env, ""); }
        size_t m = std::min(chunk, toks.size() - i);
        llama_batch b = llama_batch_get_one(toks.data() + i, (int32_t) m);
        if (llama_decode(g_ctx, b) != 0) { g_cached.clear(); llama_memory_clear(mem, true); LOGE("decode(prompt) falló"); return g_cancel ? toBytes(env, "") : nullptr; }
        g_cached.insert(g_cached.end(), toks.begin() + (long) i, toks.begin() + (long) (i + m));
    }

    const double t1 = tNow();
    // --- muestreo ---
    llama_sampler *smpl = llama_sampler_chain_init(llama_sampler_chain_default_params());
    if (!gram.empty()) {
        llama_sampler *g = llama_sampler_init_grammar(g_vocab, gram.c_str(), "root");
        if (!g) { llama_sampler_free(smpl); LOGE("gramática inválida"); return nullptr; }
        llama_sampler_chain_add(smpl, g);
    }
    llama_sampler_chain_add(smpl, llama_sampler_init_penalties(llama_vocab_n_tokens(g_vocab), 256, repeat, 0.0f, 0.0f));
    llama_sampler_chain_add(smpl, llama_sampler_init_top_k(50));
    llama_sampler_chain_add(smpl, llama_sampler_init_top_p(topP, 1));
    llama_sampler_chain_add(smpl, llama_sampler_init_temp(temp));
    llama_sampler_chain_add(smpl, llama_sampler_init_dist((uint32_t) seed));

    std::string out, pending;
    char buf[256];
    bool stop = false;
    for (int i = 0; i < maxTokens && !stop; i++) {
        if (g_cancel) break;
        llama_token t = llama_sampler_sample(smpl, g_ctx, -1);
        if (llama_vocab_is_eog(g_vocab, t)) break;
        int len = llama_token_to_piece(g_vocab, t, buf, (int32_t) sizeof(buf), 0, false);
        if (len > 0) pending.append(buf, (size_t) len);
        size_t ok = completeUtf8(pending);
        if (ok > 0) {
            std::string piece = pending.substr(0, ok);
            pending.erase(0, ok);
            out += piece;
            jbyteArray arr = toBytes(env, piece);
            jboolean cont = env->CallBooleanMethod(cb, onText, arr);
            env->DeleteLocalRef(arr);
            if (env->ExceptionCheck()) { env->ExceptionClear(); stop = true; }
            else if (!cont) stop = true;
        }
        llama_batch b = llama_batch_get_one(&t, 1);
        if (llama_decode(g_ctx, b) != 0) break;
        g_cached.push_back(t);
    }
    llama_sampler_free(smpl);
    const double t2 = tNow();
    LOGI("gen: prompt %zu tok nuevos (%zu en cache) %.1f s = %.1f tok/s | salida %zu chars %.1f s", newToks, common, t1 - t0, newToks / std::max(t1 - t0, 1e-3), out.size(), t2 - t1);
    return toBytes(env, out);
}

}  // extern "C"
