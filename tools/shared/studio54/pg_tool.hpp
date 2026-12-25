
// Isolated entry point for Studio. UTF-8 input stays in pipes, never in argv.
#include <iostream>
#include <fstream>
#include "tokenizers/qwen35_tokenizer.h"
extern "C" __attribute__((visibility("default"))) int pg_studio_tool(int argc, char** argv) {
    try {
        if(argc==5 && std::string(argv[3])=="count"){
            Qwen35Tokenizer tok(argv[4]);
            std::string text((std::istreambuf_iterator<char>(std::cin)),{});
            const std::string pre="<|im_start|>user\n";
            auto spans=pocket_moss::split(pre+text+"<|im_end|>\n<|im_start|>assistant\n<think>\n",pre.size(),pre.size()+text.size());
            size_t n=0;
            for(auto& span:spans)n+=tok.encode(span.first,nullptr).size();
            std::printf("PG_COUNT %zu\n",n);
            return 0;
        }
        if(argc!=11 || std::string(argv[3])!="classic")return 11;
        sd_ctx_params_t options; sd_ctx_params_init(&options);
        options.model_path=argv[4]; options.enable_mmap=true;
        options.backend="cpu";options.n_threads=4;
        sd_img_gen_params_t gen; sd_img_gen_params_init(&gen);
        gen.width=atoi(argv[5]);gen.height=atoi(argv[6]);
        gen.sample_params.sample_steps=atoi(argv[7]);gen.sample_params.guidance.txt_cfg=atof(argv[8]);
        gen.sample_params.sample_method=EULER_SAMPLE_METHOD;
        gen.batch_count=1;gen.seed=atoll(argv[9]);
        if(gen.width<256||gen.height<256||gen.width>1024||gen.height>1024||gen.sample_params.sample_steps<1||gen.sample_params.sample_steps>50)return 12;
        std::string p,n;std::getline(std::cin,p,'\0');std::getline(std::cin,n,'\0');
        gen.prompt=p.c_str();gen.negative_prompt=n.c_str();
        auto ctx=new_sd_ctx(&options); if(!ctx)return 13;
        sd_image_t* images=nullptr;int count=0;
        bool ok=generate_image(ctx,&gen,&images,&count);
        if(ok && count==1 && images && images[0].channel==3 && int(images[0].width)==gen.width && int(images[0].height)==gen.height){
            std::ofstream out(argv[10],std::ios::binary);
            out.write((const char*)images[0].data,gen.width*gen.height*3);out.close();ok=out.good();
        }else ok=false;
        if(images) free_sd_images(images,count);
        free_sd_ctx(ctx);return ok?0:14;
    }catch(...){return 15;}
}
