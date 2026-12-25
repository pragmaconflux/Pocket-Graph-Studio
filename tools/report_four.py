"""Build an offline gallery from stable-diffusion.cpp output. No PNGs are changed."""
from pathlib import Path
import sys, re, json
import numpy as np
from PIL import Image

root=Path(sys.argv[1])
rows={}
for path in sorted(root.glob('*.png')):
    key=path.stem
    args=path.with_suffix('.args.txt').read_text(encoding='utf-8-sig').strip()
    log=path.with_suffix('.log').read_text(encoding='utf-8-sig',errors='replace')
    def option(name):
        return args.split(name+' ',1)[1].split()[0]
    def seconds(label):
        return float(re.search(label+r' completed in ([0-9.]+) s',log)[1])
    prompt=args.split(' -p ')[1].split(' -o ')[0]
    adapter=re.search(r'<lora:([^:]+):([^>]+)>',prompt)
    if adapter:
        assert '756 / 756' in log, key
        prompt=prompt[:adapter.start()].strip()
    with Image.open(path) as img:
        arr=np.asarray(img.convert('RGB'))
        assert img.size==(int(option('-W')),int(option('-H')))
        white=round(float((arr.min(axis=2)>=250).mean()*100),2)
    rows[key]=dict(file=path.name,steps=option('--steps'),cfg=option('--cfg-scale'),
        strength=adapter[2] if adapter else '',size=option('-W'),seed=option('-s'),prompt=prompt.strip(),
        neg=args.partition(' -n ')[2],custom='--sigmas' in args,total=seconds('DGL execution'),
        sample=seconds('sample'),white=white)
    if key.startswith(('fox','snow')):print(key,rows[key]['total'],white)
pairs=[
 ('Fox · negatives','fox-1.25','fox-8-high'),
 ('Fox · CFG 1','fox-1','fox-8-full'),
 ('Fox · original 0.7','fox-1','fox-8'),
 ('Fox · 24 steps','fox-1.25','fox-24-1.25'),
 ('Fox · higher CFG','fox-1.25','fox-24-4'),
 ('Snow · exposure','snow-1.25','snow-2'),
 ('Flowers · negative prompt','flowers-1.25','flowers-1.25-neg'),
 ('Teapot · placement','mug-4-cfg1','mug-8-cfg1')]
assert all(a in rows and b in rows for _,a,b in pairs)
page="""<!doctype html>
<html lang=en><meta charset=utf-8><meta name=viewport content="width=device-width,initial-scale=1">
<title>MOSS SFT | Four, eight and twenty-four steps</title>
<style>
*{box-sizing:border-box}body{margin:0 auto;padding:24px 3vw 50px;max-width:1550px;background:#101416;color:#f4f5f2;font:16px/1.48 system-ui,sans-serif;color-scheme:dark}header,nav,.grid{display:flex;gap:12px;flex-wrap:wrap}header{align-items:center;justify-content:space-between}h1{font-size:clamp(22px,3vw,34px);letter-spacing:-1px;margin:.2em 0}small,b,summary{color:#afe4d4}small{letter-spacing:1.4px;font-weight:650}button,select{border:1px solid #435157;background:#1d2529;color:inherit;border-radius:7px;padding:9px 12px;font:inherit;cursor:pointer}button:hover,select:hover{border-color:#afe4d4}button[aria-pressed=true]{color:#0d201b;background:#afe4d4}nav{gap:6px;margin:18px 0}nav button{font-size:14px}article{flex:1;min-width:0}select{width:100%;font-weight:600;margin-bottom:10px}img{display:block;width:100%;aspect-ratio:1;border-radius:8px}p,.info{color:#beccce;margin:.6em 0;font-size:15px}p{max-width:100ch}.info{font-variant-numeric:tabular-nums}summary{cursor:pointer}details{margin-top:12px;border-top:1px solid #334044;padding:12px 0}footer{margin-top:20px;border-top:1px solid #334044;padding:12px 0}a{color:#afe4d4} @media(max-width:720px){.grid{display:block}article{margin-bottom:20px}}
</style>
<header><div><small>POCKET GRAPH STUDIO &nbsp; / &nbsp; 0.5.1</small><h1>How many steps does the fox need?</h1></div><button id=flip>Swap sides ⇄</button></header>
<p>Compare the scarf stitches, fur and lantern. Choose a pair or pick any two renders below. Open a picture for the original PNG.</p>
<nav aria-label="Test pairs"></nav>
<div class=grid></div>
<footer>
<b>How to read these results</b>
<p>Each time comes from one PC run of MOSS SFT Q4_0 with the stock encoder, Euler and flow shift 5. Engine time includes sampling. Phone speeds will differ. Each scene uses one seed. The framing can change across adapters.</p>
<p>The four-step runs use the 60K weights and the specified noise levels except for the teapot control labeled automatic. Eight steps use the original speed LoRA. Twenty-four steps use plain SFT. A strength of 1 means full weight. Only the speed adapter was used.</p>
<p>Near-white counts pixels with all three RGB channels at 250 or above. Snow and lamps can be naturally white. Check the textures visually before judging exposure. The flower pairs isolate the effect of changing the negative prompt.</p>
</footer>
<script>
const data=ROWS, pairs=PAIRS, panels=[],buttons=[];
for (const side of ['Left','Right']){
 const p=document.createElement('article');document.querySelector('.grid').append(p);
 p.innerHTML='<select aria-label="'+side+' render"></select><a target="_blank" rel="noopener"><img></a><div class=info></div><details><summary>Prompt and settings</summary><p></p><p></p><p></p></details>';
 const s=p.querySelector('select'), img=p.querySelector('img');
 for(const [id,r] of Object.entries(data)){
 const label=({fox:'Fox',mug:'Teapot',flowers:'Flowers',snow:'Snow'})[id.split('-')[0]]+' · '+r.steps+' steps · CFG '+r.cfg+(r.strength?' · ×'+r.strength:' · plain SFT')+(r.neg?' · negatives':'')+(id==='mug-4-normal'?' · automatic':'');
 s.add(new Option(label,id))}
 s.onchange=()=>{const r=data[s.value]; img.src=p.querySelector('a').href=r.file; img.alt=s.selectedOptions[0].text;
 p.querySelector('.info').textContent=r.total.toFixed(2)+' s engine  ·  '+r.sample.toFixed(2)+' s sampling  ·  '+r.white+'% near-white';
 const d=p.querySelectorAll('p');d[0].textContent=r.prompt;d[1].textContent='Negative prompt — '+(r.neg||'none');
 d[2].textContent=r.size+' × '+r.size+'   /   Seed '+r.seed+'   /   Euler   /   '+(r.custom?'Sigmas 1, 0.91, 0.717, 0.024, 0':'Automatic schedule');
 buttons.forEach((b,i)=>b.setAttribute('aria-pressed',panels.every((q,j)=>q.value===pairs[i][j+1])))};
 panels.push(s)}
function set(a,b){panels[0].value=a;panels[1].value=b;panels.forEach(s=>s.onchange())}
for(const [label,a,b] of pairs){const e=document.createElement('button');e.textContent=label;e.onclick=()=>set(a,b);buttons.push(e);document.querySelector('nav').append(e)}
document.querySelector('#flip').onclick=()=>set(panels[1].value,panels[0].value);buttons[0].click();
</script></html>"""
(root/'Compare.html').write_text(page.replace('ROWS',json.dumps(rows).replace('<',r'\u003c')).replace('PAIRS',json.dumps(pairs)), encoding='utf-8')
print(len(rows),'renders verified')
