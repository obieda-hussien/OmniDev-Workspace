"""Synthetic bilingual correction detector; only proposes title focus text."""
import itertools,json,re,random,unicodedata
from pathlib import Path
import numpy as np
from sklearn.feature_extraction import FeatureHasher
from sklearn.linear_model import LogisticRegression
R=Path(__file__).resolve().parent
Q=re.compile(r'```.*?(?:```|$)|`[^`]*?(?:`|$)|«[^»]*(?:»|$)|“[^”]*(?:”|$)|"[^"]*(?:"|$)',re.S)
BOUND=re.compile(r'[.!?؟;؛\n]+\s*')
CUT=re.compile(r'[:：,،]')
def norm(q):
 q=unicodedata.normalize('NFKC',q).casefold().translate(str.maketrans('أإآٱىة','اااايه'))
 return re.sub(r'\s+',' ',''.join(c for c in q if c!='ـ' and not unicodedata.category(c).startswith('M'))).strip()
def cases(q,guard=False):
 raw=q[:4096]; spans=[(m.start(),m.end()) for m in Q.finditer(raw)]; v=Q.sub(lambda m:' '*len(m[0]),raw)
 starts=[m.end() for m in BOUND.finditer(v)][:24]
 out=[]
 for a in starts:
  first=BOUND.search(v,a); end=first.start() if first else len(v)
  if guard and any(a<stop and start<end for start,stop in spans): continue
  z=v[a:end].strip()
  if len(z)<6:continue
  m=CUT.search(z)
  if m and len(z[:m.start()].split())<=11 and len(z[m.end():].split())>=2:
   head=z[:m.start()]; target=z[m.end():].strip()
  else:
   head=' '.join(z.split()[:8]);target=z
  if len(target.split())>=2:out.append((head,target,bool(m)))
 return out

POS_AR=['خلينا نغير السؤال','بدل الطلب اللي فات','دلوقتي لي طلب مختلف','كفاية كده على الطلب الاول','ماعدتش عايز الموضوع ده',
 'خلي الاول بعدين','الغي اللي طلبته في الاول','طلب جديد','امسح الفكرة الاولى','نبدأ موضوع تاني','اركن اللي كنا فيه','سيب الموضوع الاول',
 'مش ده طلبي','عارف؟ غيرت رأيي','مش هنكمل في الاول','انسى السؤال اللي فات','حولنا لخطة تانية','ننتقل لموضوع تاني']
NEG_AR=['قبل ما تعمل ده','ملاحظة في نفس الموضوع','سيب المقدمة الطويلة','ده مجرد مثال','نفس اللي طلبته','خلي الباقي زي ما هو',
 'كفاية مقدمات من دي','امسح الجملة الاولى بس','الشرح يكون بشكل مختلف','خلي الشغل الاول زي ما اتفقنا','اركن التفاصيل الصغيرة','متغيرش الطلب الاول',
 'مش عايز كلام عن الكود','خلي المثال من غير تفاصيل','انسى اللي قلته عن التصميم بس','السؤال نفسه زي ما هو']
POS_EN=['switch to a different request','drop the prior request','forget my previous question','make this a new topic','let us move on',
 'abandon the first task','park the old issue','please switch topics','now I want something different','drop this idea entirely','ignore my old request',
 'replace the earlier objective','let us change direction','leave the first problem aside']
NEG_EN=['leave the introduction out','drop the screenshots only','make it shorter','keep the original task','not changing subjects','set the details aside',
 'here is an example','same thing as before','first add these notes','forget what I said about formatting','park the minor details','shorten the first paragraph',
 'do not change the first topic','remove background context']
DEV_AR=[['انهى الكلام اللي قبله','انا عايز حاجة عكس دي','مش هنشتغل على نفس السؤال','خلي الموضوع اللي فات بعيد','اسحب طلبي الاول','وجهنا لموضوع مختلف'],
 ['انهى الكلام عن الخلفية بس','نفس السؤال بشكل مختصر','متغيرش الموضوع خالص','عندي ملاحظة صغيرة','اسحب عنصر من التقرير بس','خليلنا نفس الطلب']]
DEV_EN=[['take the old objective off the table','I want a different task now','change to a new objective','skip my prior question'],
 ['take the first note out only','keep the same objective','skip my long background','dont switch subjects']]
AR=['ظبط إعدادات الصوت','حل مشكلة تخزين البيانات','اعمل قائمة لطلبات الدعم','احسب وقت التنقل','راجع قواعد قبول الملفات','لخص الملاحظات القديمة',
 'قارن خيارات البيانات','حل مشكلة البطارية','شوف صلاحية ملف الاعدادات','نظم جدول الشغل','اكتب مسودة توثيق']
EN=['Review CPU usage','Plan a code review','Draft the backup notes','Check the meeting schedule','Compare display settings','Inspect the file parser',
 'Write the maintenance notes','Check naming conventions','Verify directory sorting','Explain the offline queue']
def synth(dev=False):
 rng=random.Random(491 if dev else 412); out=[]
 bands=[(DEV_AR[0],DEV_AR[1],AR),(DEV_EN[0],DEV_EN[1],EN)] if dev else [(POS_AR,NEG_AR,AR),(POS_EN,NEG_EN,EN)]
 for ys,ns,verbs in bands:
  for label,heads in [(1,ys),(0,ns)]:
   for h in heads:
    for i in range(3 if dev else 8):
     old,new,extra=rng.sample(verbs,3)
     style=i%4
     if style==0: msg=f'{old}. {h}: {new}.'
     elif style==1: msg=f'{old}. {h}، {new}.'
     elif style==2: msg=f'{old}. {h} {new}.'
     else:msg=f'{old}. {extra}. {h}: {new}.'
     out.append((msg,label, norm(new)))
  for v in verbs:
   out.append((f'{v}. "{ys[0]}: {verbs[-1]}" مجرد مثال',0,''))
   out.append((f'{v}. {verbs[-1]}.',0,''))
 return out
def feats(row):
 h,target,p=row
 h=norm(h)
 out={'c:'+h[i:i+n]:1. for n in (2,3,4) for i in range(len(h)-n+1)}
 ws=h.split();out.update({'w:'+x:1. for x in ws})
 out.update({'b:'+a+' '+b:1. for a,b in zip(ws,ws[1:])})
 out['punct:'+str(p)]=.2
 return out
def reader(path):
 return [s.split('|',5) for s in path.read_text().splitlines() if s and not s.startswith('#')]
def infer(xs,w,b,hasher):
 if not xs:return np.empty(0)
 return hasher.transform(feats(x) for x in xs)@w+b
def decide(cands,s,t):
 if cands and max(s)>=t:return cands[int(np.argmax(s))][1]
 return ''
def validate():
 assert not cases('Do this. "Switch tasks: Open the other request"')
 assert not cases('Do this. "Unclosed. Switch tasks: Open the other request')
 assert cases('قديم. نغير: اكتب خطة تانية')[-1][1]=='اكتب خطة تانية'
 assert not cases('One task only')
def main():
 validate(); H=FeatureHasher(n_features=4096,input_type='dict',alternate_sign=True)
 train=synth(); dev=synth(True)
 x=[];y=[]
 for q,want,target in train:
  for can in cases(q):
   x.append(can);y.append(int(want and norm(can[1]).endswith(target)))
 v=H.transform(feats(c) for c in x)
 m=LogisticRegression(C=1.2,solver='liblinear',class_weight='balanced',random_state=81).fit(v,y)
 w=m.coef_[0];b=float(m.intercept_[0]);scale=float(np.abs(w).max()/127)
 qw=np.rint(w/scale).astype(np.int8)
 ds=[(cases(q),want,t) for q,want,t in dev]
 def devmetrics(th):
  false=good=miss=0
  for c,yes,t in ds:
   p=decide(c,infer(c,w,b,H),th)
   if p and (not yes or not norm(p).endswith(t)): false+=1
   elif yes and p:good+=1
   elif yes:miss+=1
  return false,good,miss
 opt=[]
 for th in np.r_[np.arange(-1,4.01,.1),10]:
  f,g,m=devmetrics(th)
  opt.append(((f,-g,-th),th,dict(wrong=f,correct=g,miss=m)))
 _,th,dm=min(opt)
 np.savez_compressed(R/'redirect-int8.npz',w=qw,scale=scale,bias=b,cut=th)
 out=dict(train_conversations=len(train),train_segments=len(x),dev_conversations=len(dev),dev=dm,cut=float(th),int8_bytes=qw.nbytes,sets={})
 allsets={f:reader(R/(f+'.tsv')) for f in ('prompts','reply_stress','unseen','quote_controls')}
 allsets['legacy']=[]
 for l in (R/'model'/'pairs.tsv').read_text().splitlines():
  r=l.split('\t')
  if r[0] in ('split','train'):continue
  allsets['legacy'].append([f'L{len(allsets["legacy"])+1}','legacy','',r[2],r[3],'.*'])
 for fname,rows in allsets.items():
  pred=[]
  for id,cat,focus,q,r,gold in rows:
   cs=cases(q,guard=True)
   a=decide(cs,infer(cs,w,b,H),th)
   x=decide(cs,infer(cs,qw.astype(np.float64)*scale,b,H),th)
   pred.append([id,cat,focus,q,r,gold,a,x])
  out['sets'][fname]=dict(threshold_parity=sum(r[-1]==r[-2] for r in pred),chosen=sum(bool(r[-1]) for r in pred),
                       title_focus_false_changes=sum(bool(r[-1]) and r[1].startswith('keep-') for r in pred))
  (R/(fname+'-input.json')).write_text(json.dumps([[*r] for r in pred],ensure_ascii=False,indent=2)+'\n')
  # Cells other than the regex cannot contain a vertical bar in these fixtures.
  (R/(fname+'-jvm.txt')).write_text('\n'.join('\t'.join(r) for r in pred)+'\n')
 (R/'fit-report.json').write_text(json.dumps(out,indent=2)+'\n')
 print(json.dumps(out,indent=2))
if __name__=='__main__':main()
