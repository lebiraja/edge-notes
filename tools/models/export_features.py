# Copyright 2026 Lebi Raja
# SPDX-License-Identifier: Apache-2.0
"""Waveform[1,N] -> normalized 80-mel features[1,80,T] for the IndicConformer models, as one small ONNX graph."""
import torch,numpy as np,json,soundfile as sf,onnxruntime as ort,torchaudio
torch.set_num_threads(2)
W,NF,H=400,512,160
class F(torch.nn.Module):
    def __init__(s):
        super().__init__(); t=torch.arange(W,dtype=torch.float64); win=.5-.5*torch.cos(2*np.pi*t/(W-1)); f=torch.arange(NF//2+1,dtype=torch.float64)[:,None]
        pre=torch.eye(W,dtype=torch.float64); pre[torch.arange(1,W),torch.arange(W-1)]=-.97; pre[0,0]=.03
        k=torch.cat([torch.cos(2*np.pi*f*t/NF)*win,-torch.sin(2*np.pi*f*t/NF)*win])@pre
        s.register_buffer('k',k.float()[:,None]); s.register_buffer('m',torchaudio.functional.melscale_fbanks(NF//2+1,0.,8000.,80,16000,norm='slaney',mel_scale='slaney'))
    def forward(s,a):
        y=torch.nn.functional.conv1d(torch.nn.functional.pad(a[:,None],(120,280),mode='reflect'),s.k,stride=H)[:,:,:(a.shape[1]+80)//H]
        r,i=y.chunk(2,1); x=torch.log(torch.clamp((r*r+i*i).transpose(1,2)@s.m,min=1.1920929e-7))
        u=x.mean(1,keepdim=True); return ((x-u)/(((x-u)**2).mean(1,keepdim=True).sqrt()+1e-5)).transpose(1,2)
m=F().eval(); a=torch.randn(1,48000)*.1
torch.onnx.export(m,(a,),'models/feats.onnx',input_names=['audio'],output_names=['features'],dynamic_axes={'audio':{1:'n'},'features':{2:'t'}},opset_version=17,dynamo=False)
