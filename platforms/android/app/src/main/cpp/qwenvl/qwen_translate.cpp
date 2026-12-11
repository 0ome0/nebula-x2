// SPDX-License-Identifier: GPL-3.0+
#include "qwen_translate.h"

#include "llama.h"
#include "mtmd.h"
#include "mtmd-helper.h"

#include <algorithm>
#include <vector>

namespace qwenvl {

struct Engine {
    llama_model* model = nullptr;
    mtmd_context* vision = nullptr;
    int n_threads = 4;
};

static void quiet_log(ggml_log_level level, const char* text, void*) {
#ifdef QWENVL_VERBOSE
    fputs(text, stderr);
#else
    (void)level; (void)text;
#endif
}

Engine* load(const std::string& model_path, const std::string& mmproj_path, int n_threads, std::string& err) {
    static bool backend_ready = false;
    if (!backend_ready) {
        llama_log_set(quiet_log, nullptr);
        mtmd_helper_log_set(quiet_log, nullptr);
        llama_backend_init();
        backend_ready = true;
    }
    auto* e = new Engine();
    e->n_threads = std::max(1, n_threads);

    llama_model_params mp = llama_model_default_params();
    mp.n_gpu_layers = 0; // CPU only: the GPU belongs to the emulator
    e->model = llama_model_load_from_file(model_path.c_str(), mp);
    if (!e->model) { err = "could not load the model file"; delete e; return nullptr; }

    mtmd_context_params vp = mtmd_context_params_default();
    vp.use_gpu = false;
    vp.n_threads = e->n_threads;
    vp.print_timings = false;
    vp.warmup = false;
    // Fewer image tokens = much faster on a tablet CPU; still enough to read game text.
    vp.image_max_tokens = 768;
    e->vision = mtmd_init_from_file(mmproj_path.c_str(), e->model, vp);
    if (!e->vision || !mtmd_support_vision(e->vision)) {
        err = "could not load the vision projector";
        unload(e);
        return nullptr;
    }
    return e;
}

std::string run(Engine* e, const uint8_t* rgb, int w, int h, const std::string& system, const std::string& user,
                int max_tokens, const std::atomic<bool>* cancel, std::string& err) {
    if (!e) { err = "model not loaded"; return ""; }

    llama_context_params cp = llama_context_default_params();
    cp.n_ctx = 4096;
    cp.n_batch = 1024;
    cp.n_ubatch = 1024;
    cp.n_threads = e->n_threads;
    cp.n_threads_batch = e->n_threads;
    llama_context* lctx = llama_init_from_model(e->model, cp);
    if (!lctx) { err = "could not create the inference context"; return ""; }

    std::string out;
    // w == 0: a text-only request (story recap); no picture, no media marker.
    const bool has_image = w > 0 && h > 0 && rgb;
    mtmd_bitmap* bmp = has_image ? mtmd_bitmap_init((uint32_t)w, (uint32_t)h, rgb) : nullptr;
    mtmd_input_chunks* chunks = mtmd_input_chunks_init();
    const llama_vocab* vocab = llama_model_get_vocab(e->model);
    llama_sampler* smpl = nullptr;

    do {
        // Qwen chat format (ChatML). The media marker becomes the vision tokens.
        std::string prompt = "<|im_start|>system\n" + system + "<|im_end|>\n<|im_start|>user\n" +
                             (has_image ? std::string(mtmd_default_marker()) : std::string()) + user + "<|im_end|>\n<|im_start|>assistant\n";
        mtmd_input_text text{prompt.c_str(), prompt.size(), true, true};
        const mtmd_bitmap* bitmaps[] = {bmp};
        if (mtmd_tokenize(e->vision, chunks, &text, bitmaps, has_image ? 1 : 0) != 0) { err = "could not prepare the image"; break; }

        llama_pos n_past = 0;
        if (mtmd_helper_eval_chunks(e->vision, lctx, chunks, 0, 0, (int32_t)cp.n_batch, true, &n_past) != 0) {
            err = "could not read the image";
            break;
        }

        auto sp = llama_sampler_chain_default_params();
        smpl = llama_sampler_chain_init(sp);
        llama_sampler_chain_add(smpl, llama_sampler_init_penalties(llama_vocab_n_tokens(vocab), 64, 1.1f, 0.0f, 0.0f));
        llama_sampler_chain_add(smpl, llama_sampler_init_greedy());

        llama_batch batch = llama_batch_init(1, 0, 1);
        for (int i = 0; i < max_tokens; ++i) {
            if (cancel && cancel->load()) { err = "cancelled"; break; }
            llama_token tok = llama_sampler_sample(smpl, lctx, -1);
            if (llama_vocab_is_eog(vocab, tok)) break;
            char piece[256];
            int n = llama_token_to_piece(vocab, tok, piece, sizeof(piece), 0, false);
            if (n > 0) out.append(piece, (size_t)n);

            batch.n_tokens = 1;
            batch.token[0] = tok;
            batch.pos[0] = n_past++;
            batch.n_seq_id[0] = 1;
            batch.seq_id[0][0] = 0;
            batch.logits[0] = 1;
            if (llama_decode(lctx, batch) != 0) { err = "generation failed"; break; }
        }
        llama_batch_free(batch);
    } while (false);

    if (smpl) llama_sampler_free(smpl);
    mtmd_input_chunks_free(chunks);
    if (bmp) mtmd_bitmap_free(bmp);
    llama_free(lctx);
    return err.empty() ? out : std::string();
}

void unload(Engine* e) {
    if (!e) return;
    if (e->vision) mtmd_free(e->vision);
    if (e->model) llama_model_free(e->model);
    delete e;
}

} // namespace qwenvl
