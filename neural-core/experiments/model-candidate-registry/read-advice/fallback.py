from pathlib import Path
import numpy as np
from sklearn.feature_extraction import FeatureHasher
from model_fit import feat
import re
root=Path(__file__).resolve().parent
split=re.compile(r'(?:,|،)?\s+(?:and\s+then|then|وبعدين|وبعد\s+كده|وبعد\s+ذلك|ثم)\s+',re.I)
with np.load(root/'scoped-int8.npz',allow_pickle=False) as src:
 w=src['coef']*src['scale'][:,None]; b=src['bias']; labs=src['labels']; cut=float(src['threshold'])
rows=[]
for path in ('steps.tsv','fresh.tsv','challenge.tsv'):
 for l in (root/path).read_text().splitlines():
  if l and not l.startswith('#'):
   for seg in split.split(l.split('^',3)[-1]):
    s=seg.strip(' ,،;؛:\n\t')
    if s:rows.append(s)
H=FeatureHasher(n_features=4096,input_type='dict')
v=H.transform(feat(r,True) for r in rows)@w.T+b
i=np.argsort(-v,axis=1,kind='stable')
ix=np.arange(len(v))
with (root/'fallback.tsv').open('w') as f:
 for t,k,g in zip(rows,i[:,0],v[ix,i[:,0]]-v[ix,i[:,1]],strict=True):
  if g>=cut and labs[k]!='NONE':print(t,labs[k],sep='\t',file=f)
