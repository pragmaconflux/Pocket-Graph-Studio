# Rebuild static candidate vectors for the offline prompt assistant.
from pathlib import Path
import numpy as np, onnxruntime as ort, re, unicodedata
root=Path(__file__).resolve().parents[1]/'app/src/main/assets/studio54'
lines="""portrait of a person | natural skin texture, catchlights in both eyes, softly blurred background
group photograph of friends | distinct faces, visible space between each person, balanced framing
a hand holding an object | clearly visible grip, natural finger placement, close focus
cat dog fox pet animal | individual strands of fur, alert eyes, subtle rim light
bird wings in flight | separated wing feathers, crisp silhouette against the sky
wild animals in a forest | dappled light through the trees, fine natural textures
snow in winter | textured snow in the highlights, blue shadows, soft reflected light
desert sand mountains | wind-sculpted ridges, atmospheric depth, warm side light
ocean beach waves | translucent water, foam along the shoreline, light on the ripples
landscape nature mountains | layered distance, clear horizon, detailed foreground
plants flowers garden | delicate petal textures, translucent leaf edges, soft diffused light
night city neon | luminous signs, deep shadows, reflected lights on the street
building architecture house | straight vertical lines, realistic materials, balanced perspective
room interior furniture | soft window light, believable proportions, contact shadows
spaceship science fiction robot | brushed metal panels, mechanical joints, fine surface wear
a car motorcycle vehicle | accurate wheel perspective, coherent reflections on the bodywork
food meal cooking | appetizing texture, soft directional light, true-to-life colors
product on a table still life | clean outlines, contact shadows, subtle surface reflections
text logo typography sign | crisp letterforms, generous spacing, high contrast
fantasy dragon castle | layered mist, dramatic scale, intricate weathered details
comic illustration anime | precise linework, clear silhouettes, controlled color palette
painting watercolor | layered translucent washes, paper grain, soft edges
oil painting fine art | visible brushstrokes, layered pigments, rich midtones
professional studio photograph | controlled highlights, balanced exposure, natural contrast
sports action running | dynamic pose, sharp subject, directional motion in the background
astronomy stars space galaxy | points of starlight, subtle variations in brightness, deep blacks
a close up macro photo | fine surface detail, shallow depth of field, precise focus
two objects left right | distinct separated silhouettes, both objects fully visible within the frame"""
vocab={x:i for i,x in enumerate((root/'vocab.txt').read_text(encoding='utf-8').splitlines())}
sess=ort.InferenceSession(str(root/'mini.onnx'),providers=['CPUExecutionProvider'])
def embed(text):
 ids=[101]
 for w in text.strip().split():
  while w:
   s=next((s for s in range(len(w),0,-1) if w[:s] in vocab and w[:s]!="##" and w[:s]!="#"),None)
   if not s or w=='##':ids.append(100);break
   ids.append(vocab[w[:s]])
   w='##'+w[s:] if s<len(w) else ''
 ids.append(102)
 x=np.array([ids],np.int64)
 y=sess.run(None,dict(input_ids=x,attention_mask=np.ones_like(x),token_type_ids=np.zeros_like(x)))[0][0].mean(0)
 return y/np.linalg.norm(y)
pairs=[x.split(' | ') for x in lines.splitlines()]
arr=np.stack([embed(a) for a,b in pairs])
(root/'phrases.txt').write_text('\n'.join(b for a,b in pairs),encoding='utf8')
arr.astype('>f4').tofile(root/'vectors.bin')
for t in ['fox wearing a scarf','a car on a road','blue night city','a cat in the snow']:
 print(t,pairs[np.argmax(arr@embed(t))])
