// Studio runs the experimental engine in a dedicated MOSS process only.
        if (const char* value = std::getenv("PG_SUBTRACT")) {
            const char* ack = std::getenv("PG_SUBTRACT_ACK");
            auto llm = std::dynamic_pointer_cast<LLMEmbedder>(sd->cond_stage_model);
            if (!ack || !llm || !llm->tokenizer || sd->version != VERSION_MOSS_IMAGE ||
                request->guidance.txt_cfg != 1.f || request->use_uncond ||
                request->negative_prompt.empty()) {
                LOG_ERROR("PG subtraction requires MOSS, CFG 1 and both prompts");
                return std::nullopt;
            }
            auto cp = condition_params;
            cp.text = request->negative_prompt;
            const auto negative = nm_learned_condition(sd, sd_img_gen_params, cp);
            auto& a = cond.c_crossattn;
            const auto& b = negative.c_crossattn;
            const size_t head = llm->tokenizer->encode("<|im_start|>user\n", nullptr).size();
            const size_t tail = llm->tokenizer->encode("<|im_end|>\n<|im_start|>assistant\n<think>\n", nullptr).size();
            if (a.dim()<2 || b.dim()<2 || a.shape()[0]!=b.shape()[0] ||
                a.numel()!=a.shape()[0]*a.shape()[1] || b.numel()!=b.shape()[0]*b.shape()[1] ||
                !pg_subtract(a.data(),b.data(),a.shape()[0],a.shape()[1],b.shape()[1],
                             head,tail,std::strtod(value,nullptr))) {
                LOG_ERROR("Invalid MOSS conditioning for PG subtraction");
                return std::nullopt;
            }
            FILE* f = std::fopen(ack,"wb");
            if (!f) return std::nullopt;
            std::fprintf(f,"applied width=%lld positiveTokens=%lld negativeTokens=%lld",
                         (long long)a.shape()[0],(long long)a.shape()[1],(long long)b.shape()[1]);
            std::fclose(f);
        }
