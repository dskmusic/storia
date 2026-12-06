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
#include <cstdio>
#include <cctype>
#include <sched.h>
#include <dirent.h>
#include <unistd.h>
#include <cstdlib>
#include <cstring>
#include "llama.h"
#include "ggml-backend.h"

#define TAG "Storia"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, TAG, __VA_ARGS__)

namespace {
llama_model *g_model = nullptr;
llama_context *g_ctx = nullptr;
const llama_vocab *g_vocab = nullptr;
// Dos "ranuras" de KV-cache (secuencias 0 y 1): la 0 es la conversación/historia principal, la 1 las tareas auxiliares (prompt de imagen, traducciones…),
// para que estas no borren el prefijo de la principal y no haya que releerlo entero en el siguiente turno.
std::vector<llama_token> g_slot[2];
std::atomic<bool> g_cancel{false};
std::mutex g_mu;
double g_stats[4] = {0, 0, 0, 0};   // última generación: tokens leídos, s leyendo, tokens escritos, s escribiendo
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
    g_slot[0].clear(); g_slot[1].clear();
}

// Decodifica [n] tokens de la secuencia [seq] a partir de la posición [pos0]; logits solo del último si [last].
int decodeSeq(const llama_token *t, int n, int pos0, int seq, bool last) {
    llama_batch b = llama_batch_init(n, 0, 1);
    for (int k = 0; k < n; k++) { b.token[k] = t[k]; b.pos[k] = pos0 + k; b.n_seq_id[k] = 1; b.seq_id[k][0] = seq; b.logits[k] = (last && k == n - 1) ? 1 : 0; }
    b.n_tokens = n;
    int rc = llama_decode(g_ctx, b);
    llama_batch_free(b);
    return rc;
}
}  // namespace

extern "C" {

// Carga el modelo (si es un GGUF partido, la ruta del primer trozo). Devuelve "" si todo va bien o el motivo del fallo.
JNIEXPORT jstring JNICALL
Java_com_dskmusic_storia_llm_Llm_nativeLoad(JNIEnv *env, jobject, jstring path, jint nCtx, jint nThreads, jint nThreadsBatch, jstring libDir) {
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
    cp.n_batch = 512;
    cp.n_ubatch = 512;
    cp.n_seq_max = 2;
    cp.swa_full = true;   // Gemma 3 (atención por ventana): sin esto, al reutilizar el prefijo se pierden celdas fuera de la ventana y degrada
    cp.kv_unified = true;   // las dos secuencias comparten las N_CTX celdas
    cp.n_threads = nThreads;
    cp.n_threads_batch = nThreadsBatch;   // con 8 hilos el prompt iba +14 % en reposo, pero con el móvil cargado las esperas entre hilos lo empeoran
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
    g_slot[0].clear(); g_slot[1].clear();
}

JNIEXPORT jint JNICALL Java_com_dskmusic_storia_llm_Llm_nativeCount(JNIEnv *env, jobject, jbyteArray text) {
    std::lock_guard<std::mutex> lk(g_mu);
    if (!g_vocab) return -1;
    std::string s = toStr(env, text);
    int n = -llama_tokenize(g_vocab, s.c_str(), (int32_t) s.size(), nullptr, 0, false, true);
    return n < 0 ? 0 : n;
}

// Algunos sistemas (MIUI) confinan los hilos pesados a 3 núcleos; con 6 hilos del modelo eso los frena hasta 10x. Devolvemos a todos los hilos del proceso el acceso a todos los núcleos.
static int unpinAll() {
    const int n = (int) sysconf(_SC_NPROCESSORS_CONF);
    cpu_set_t all; CPU_ZERO(&all); for (int i = 0; i < n && i < CPU_SETSIZE; i++) CPU_SET(i, &all);
    int fixed = 0;
    if (DIR* d = opendir("/proc/self/task")) {
        while (dirent* e = readdir(d)) {
            const int tid = atoi(e->d_name); if (tid <= 0) continue;
            cpu_set_t cur; CPU_ZERO(&cur);
            if (sched_getaffinity(tid, sizeof cur, &cur) == 0 && CPU_COUNT(&cur) < n && sched_setaffinity(tid, sizeof all, &all) == 0) fixed++;
        }
        closedir(d);
    }
    return fixed;
}

JNIEXPORT jdoubleArray JNICALL Java_com_dskmusic_storia_llm_Llm_nativeStats(JNIEnv *env, jobject) {
    jdoubleArray a = env->NewDoubleArray(4);
    env->SetDoubleArrayRegion(a, 0, 4, g_stats);
    return a;
}

JNIEXPORT jint JNICALL Java_com_dskmusic_storia_llm_Llm_nativeUnpin(JNIEnv *, jobject) { return unpinAll(); }

// diagnóstico de rendimiento: fallos de página mayores del proceso (si suben mucho, el modelo se está reexpulsando de la RAM) y carga del sistema
static long majFaults() { long v = 0; FILE* f = fopen("/proc/self/stat", "r"); if (!f) return 0; char buf[1024]; if (fgets(buf, sizeof buf, f)) { char* p = strrchr(buf, ')'); if (p) { int i = 0; char* tok = strtok(p + 2, " "); while (tok && ++i < 10) tok = strtok(nullptr, " "); if (tok) v = atol(tok); } } fclose(f); return v; }
static double loadAvg() { double v = 0; FILE* f = fopen("/proc/loadavg", "r"); if (f) { if (fscanf(f, "%lf", &v) != 1) v = 0; fclose(f); } return v; }

// Genera a partir de [prompt] (ya con la plantilla de chat aplicada). [cb] es un Llm.Sink: fun onText(b: ByteArray): Boolean (false = parar).
// Devuelve el texto generado (UTF-8) o null si falló; "" si se canceló sin texto.
JNIEXPORT jbyteArray JNICALL
Java_com_dskmusic_storia_llm_Llm_nativeGenerate(JNIEnv *env, jobject, jbyteArray prompt, jbyteArray grammar, jint maxTokens,
                                                  jfloat temp, jfloat topP, jfloat repeat, jint seed, jint slotArg, jint histPen, jobject cb, jobject prog) {
    std::lock_guard<std::mutex> lk(g_mu);
    if (!g_ctx) return nullptr;
    g_cancel = false;
    const int slot = slotArg == 1 ? 1 : 0;
    std::vector<llama_token> &cached = g_slot[slot];
    jclass cls = env->GetObjectClass(cb);
    jmethodID onText = env->GetMethodID(cls, "onText", "([B)Z");
    jmethodID onProg = prog ? env->GetMethodID(env->GetObjectClass(prog), "onProgress", "(II)V") : nullptr;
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
    // la otra ranura ocupa celdas del mismo cache: si no cabe todo, se sacrifica (es la auxiliar o la principal, la que no se esté usando)
    const int other = 1 - slot;
    llama_memory_t mem = llama_get_memory(g_ctx);
    if ((uint32_t) n + (uint32_t) maxTokens + (uint32_t) g_slot[other].size() > nCtx) {
        llama_memory_seq_rm(mem, other, -1, -1);
        g_slot[other].clear();
    }
    size_t common = 0;
    while (common < cached.size() && common < toks.size() - 1 && cached[common] == toks[common]) common++;   // al menos 1 token nuevo
    if (!llama_memory_seq_rm(mem, slot, (llama_pos) common, -1)) { llama_memory_seq_rm(mem, slot, -1, -1); common = 0; }
    cached.resize(common);

    auto tNow = []() { return std::chrono::duration<double>(std::chrono::steady_clock::now().time_since_epoch()).count(); };
    const double t0 = tNow();
    const long mf0 = majFaults();
    { const int fx = unpinAll(); if (fx > 0) LOGI("hilos liberados de un confinamiento de núcleos: %d", fx); }
    const size_t newToks = toks.size() - common;
    const size_t chunk = 256;   // el abort_callback corta también a mitad de un lote; tras cancelar se conserva lo ya leído
    // modelos híbridos/recurrentes (LFM2, Falcon-H1, Granite-H) no pueden recortar a medias: si falla, se vacía la ranura entera
    auto dropPartial = [&]() { if (!llama_memory_seq_rm(mem, slot, (llama_pos) cached.size(), -1)) { llama_memory_seq_rm(mem, slot, -1, -1); cached.clear(); } };
    if (onProg) env->CallVoidMethod(prog, onProg, 0, (jint) newToks);
    for (size_t i = common; i < toks.size(); i += chunk) {
        if (g_cancel) { dropPartial(); return toBytes(env, ""); }
        size_t m = std::min(chunk, toks.size() - i);
        if (decodeSeq(toks.data() + i, (int) m, (int) i, slot, i + m == toks.size()) != 0) {
            dropPartial();
            if (g_cancel) return toBytes(env, "");
            LOGE("decode(prompt) falló"); return nullptr;
        }
        cached.insert(cached.end(), toks.begin() + (long) i, toks.begin() + (long) (i + m));
        if (onProg) { env->CallVoidMethod(prog, onProg, (jint) (i + m - common), (jint) newToks); if (env->ExceptionCheck()) env->ExceptionClear(); }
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
    // histPen > 0: los últimos histPen tokens del prompt (sin tokens de control ni espacios) también cuentan para la penalización,
    // así el modelo no calca sus mensajes anteriores del chat. Los tokens de control (fin de turno) se excluyen para que pueda terminar.
    if (histPen > 0 && repeat > 1.0f) {
        char pb[64];
        for (size_t i = toks.size() > (size_t) histPen ? toks.size() - (size_t) histPen : 0; i < toks.size(); i++) {
            if (llama_vocab_is_control(g_vocab, toks[i]) || llama_vocab_is_eog(g_vocab, toks[i])) continue;
            int len = llama_token_to_piece(g_vocab, toks[i], pb, (int32_t) sizeof(pb), 0, false);
            bool blank = true;
            for (int k = 0; k < len; k++) if (!isspace((unsigned char) pb[k])) { blank = false; break; }
            if (!blank) llama_sampler_accept(smpl, toks[i]);
        }
    }
    llama_sampler_chain_add(smpl, llama_sampler_init_top_k(50));
    llama_sampler_chain_add(smpl, llama_sampler_init_top_p(topP, 1));
    llama_sampler_chain_add(smpl, llama_sampler_init_temp(temp));
    llama_sampler_chain_add(smpl, llama_sampler_init_dist((uint32_t) seed));

    std::string out, pending;
    char buf[256];
    bool stop = false;
    int nOut = 0;
    for (int i = 0; i < maxTokens && !stop; i++) {
        if (g_cancel) break;
        llama_token t = llama_sampler_sample(smpl, g_ctx, -1);
        nOut++;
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
        if (decodeSeq(&t, 1, (int) cached.size(), slot, true) != 0) { dropPartial(); break; }
        cached.push_back(t);
    }
    llama_sampler_free(smpl);
    const double t2 = tNow();
    g_stats[0] = (double) newToks; g_stats[1] = t1 - t0; g_stats[2] = (double) nOut; g_stats[3] = t2 - t1;
    LOGI("gen[%d]: prompt %zu tok nuevos (%zu en cache) %.1f s = %.1f tok/s | salida %zu chars %d tok %.1f s = %.1f tok/s | majflt +%ld carga %.1f", slot, newToks, common, t1 - t0, newToks / std::max(t1 - t0, 1e-3), out.size(), nOut, t2 - t1, nOut / std::max(t2 - t1, 1e-3), majFaults() - mf0, loadAvg());
    return toBytes(env, out);
}

}  // extern "C"
