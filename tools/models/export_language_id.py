# Copyright 2026 Lebi Raja
# SPDX-License-Identifier: Apache-2.0
"""Export VoxLingua ECAPA as waveform[1,N] -> log-probs over ta,ml,te,kn,hi,en. STFT is a conv so any ORT build runs it."""
import pathlib,torch,json,numpy as np,soundfile as sf,onnxruntime as ort
from speechbrain.inference.classifiers import EncoderClassifier
root=pathlib.Path(__file__).resolve().parent.parent; m=str(root/'models/voxlingua-ecapa'); torch.set_num_threads(4)
C=EncoderClassifier.from_hparams(source=m,savedir=m+'/sb',overrides={'pretrained_path':m}); lab=C.hparams.label_encoder; L=['ta','ml','te','kn','hi','en']
idx=[next(i for i,v in lab.ind2lab.items() if v.split(':')[0].strip()==l) for l in L]
fe=C.mods.compute_features; st=fe.compute_STFT; fb=fe.compute_fbanks; n=st.n_fft; hop=st.hop_length; win=st.win_length; print('stft',n,hop,win,'mels',fb.n_mels)
class W(torch.nn.Module):
    def __init__(s):
        super().__init__(); t=torch.arange(n)/n; f=torch.arange(n//2+1)[:,None]; w=torch.zeros(n); o=(n-win)//2; w[o:o+win]=st.window
        s.register_buffer('k',torch.cat([torch.cos(2*np.pi*f*t)*w,-torch.sin(2*np.pi*f*t)*w])[:,None]); s.emb=C.mods.embedding_model; s.cls=C.mods.classifier
        x=torch.eye(n//2+1)[None]; f0=fb.log_mel; fb.log_mel=False; s.register_buffer('mel',fb(x)[0].clone()); fb.log_mel=f0
    def forward(s,a):
        y=torch.nn.functional.conv1d(torch.nn.functional.pad(a[:,None],(n//2,n//2)),s.k,stride=hop); r,i=y.chunk(2,1); p=(r*r+i*i).transpose(1,2)@s.mel
        d=10*torch.log10(torch.clamp(p,min=1e-10)); d=torch.maximum(d,d.amax(dim=(1,2),keepdim=True)-fb.top_db); d=d-d.mean(1,keepdim=True)
        return torch.log_softmax(s.cls(s.emb(d))[:,0][:,idx],-1)
w=W().eval(); a=torch.tensor(sf.read(root/'data/fl_ta/0.wav',dtype='float32')[0][:80000])[None]
with torch.no_grad(): ref=torch.log_softmax(C.classify_batch(a)[0][0][idx],-1); mine=w(a)[0]
print('ref ',ref.numpy().round(3)); print('mine',mine.numpy().round(3))
out=root/'models/lid'; out.mkdir(exist_ok=True)
torch.onnx.export(w,(a,),str(out/'indic_lid.onnx'),input_names=['audio'],output_names=['logp'],dynamic_axes={'audio':{1:'n'}},opset_version=17,dynamo=False)
s=ort.InferenceSession(str(out/'indic_lid.onnx')); ok=tot=0; mx=0
for l in L:
    for x in json.loads((root/f'data/fl_{l}/manifest.json').read_text())[:6]:
        b=sf.read(x['wav'],dtype='float32')[0][:112000][None]; p=s.run(None,{'audio':b})[0][0]
        with torch.no_grad(): r=torch.log_softmax(C.classify_batch(torch.tensor(b))[0][0][idx],-1).numpy()
        mx=max(mx,abs(np.exp(p)-np.exp(r)).max()); ok+=L[p.argmax()]==l; tot+=1
print(f'ONNX vs original: max prob diff {mx:.4f}; correct {ok}/{tot}'); print((out/'indic_lid.onnx').stat().st_size/1e6,'MB')
