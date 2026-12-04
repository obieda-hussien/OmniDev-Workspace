"""Bilingual contrastive classification pilot: mark a real topic switch, not a mention."""
from pathlib import Path
from itertools import product
import re,json,hashlib
import numpy as np
from scipy.sparse import vstack
from sklearn.feature_extraction import FeatureHasher
from sklearn.linear_model import LogisticRegression
from guarded import norm,Q
R=Path(__file__).resolve().parent
SOURCES={
'ar':['شوف خلل الصوت في الجهاز','اكتب كلام رسمي عن المحل','جهز مواعيد الشغل بدري','راجع الدروس واقرا قبل الامتحان',
      'لخص دراسات السفر والمواصلات','فسر فشل ارسال الرسالة','قارن مميزات النظام الجديد','شغل مزامنة التطبيق'],
'en':['Check the display and audio settings','Write an office report','Arrange the weekly calendar','Explain the repository tests',
      'Find articles about migration','Read the recent Telegram messages','Sync the connected accounts','Review device heating']}
TRAIN={
'ar':[
('سيب الطلب اللي فات واعمل ده: {t}','سيب الكلام الزائد بس، {t} مثال مش مطلوب'),
('غيرت رأيي واختياري التاني هو {t}','غيرت رأيي في طول الكلام، مش عايز {t} دلوقتي'),
('مش مكملين نفس الحاجة، عايز {t}','مش مكملين نفس طريقة الشرح، {t} في شات تاني'),
('هنبدأ حاجة تانية بدل القديمة: {t}','هكتب ملحوظة للحاجة التانية: {t} خليه بعدين'),
('اللي كنت طالبه خلاص لغيتُه، {t}','اللي كنت طالبه لسة زي ما هو، {t} مش جزء منه'),
('طلب جديد مش تابع للأول: {t}','سؤال من شات قديم مش تابع للأول: {t}'),
('اتحول لمهمة مختلفة: {t}','اتحول لصياغة مختلفة في نفس المهمة؛ {t} ده نص مثال'),
('بدل الموضوع الحالي اشتغل على {t}','بدل الشكل الحالي فقط، “{t}” اقتباس مش موضوع جديد'),
('طلعني من الحوار ده، {t}','طلع الكلام ده من الحوار بس، {t} مش مطلوب'),
('اعمل {t} ونوقف المطلوب الأول','اعمل المقدمة أقصر ونكمل المطلوب الأول؛ {t} مجرد اقتراح لبعدين'),
('نغير اتجاه الشغل عشان تعمل {t}','نغير سطور الشغل بس مش اتجاهه، {t} من سياق تاني'),
('خلصنا من الهدف الأول والهدف التاني: {t}','خلصنا من أول فقرة، لسة نفس الهدف، {t} ده مثال'),
('انسى المهمة الاولى وابدأ {t}','انسى المثال الاول بس، {t} سيبه لسياق تاني'),
],
'en':[
('Drop the previous task and do this instead: {t}','Drop the long explanation only; {t} is an example, not the request'),
('Switch to a new subject: {t}','Switch the formatting, not the subject; “{t}” was only a quote'),
('I am replacing the last request with {t}','I am replacing the last heading only; {t} belongs in another chat'),
('Instead of the first topic, please {t}','Instead of a long intro, continue the first topic. {t} can wait'),
('New objective, not what I asked earlier: {t}','Same objective as earlier. {t} was a separate example'),
('Stop working on that and move to {t}','Stop explaining the background only; {t} is not for right now'),
('Leave the old task aside. Now do this: {t}','Leave the details aside but keep the task. {t} is a past suggestion'),
('Let us pick a completely different task: {t}','Pick a different format for the same task. {t} was copied'),
('Start this other question now: {t}','Start the same task without a long answer; "{t}" is copied from the notes'),
('Forget the first plan and deliver this: {t}','Forget the first line, not the plan; {t} for a later discussion')
]}
DEV={
'ar':[
('قفّل الحكاية السابقة واتجه لمطلوب مختلف: {t}','قفّل الحكاية عن الأسلوب بس، {t} مش من الطلب'),
('خلاص الغِ اللي قلته وبدّله بـ {t}','خلاص شيل السطر اللي قلته بس، {t} كان من محادثة غير دي'),
('من دلوقتي السؤال اتبدل: {t}','من دلوقتي النص يقصر والسؤال يفضل زي ما هو؛ {t} لاحقًا'),
('الأولوية بقت حاجة غيرها، اشتغل على {t}','الأولوية نفسها، {t} اقتباس جانبي من تقرير'),
('تعالى في طلب غير الأول: {t}','تعالى في مثال غير الأول بس؛ {t} مثال للتوضيح')],
'en':[
('End the earlier issue and do this task now: {t}','End the earlier introduction only; {t} is quoted text'),
('Put the prior task aside for a replacement: {t}','Put the extra wording aside, not the task. {t} is for later'),
('The task has changed to this: {t}','Only the phrasing has changed, not the task. {t} is a side note'),
('I want to ask something new instead: {t}','I want to edit one sentence instead; {t} is an unrelated sample')
]}
def gen(bank,dev):
 out=[]
 for l,pp in bank.items():
  things=SOURCES[l]
  for a,b in pp:
   for i in range(len(things)):
    old,t=things[i],things[(i+(3 if dev else 1))%len(things)]
    out.append((l,old,a.format(t=t),b.format(t=t)))
 return out
def features(old,q):
 old=norm(old); visible=Q.sub(' ',q); v=norm(visible)
 words=re.findall(r'[^\W_]+',v); prev=set(re.findall(r'[^\W_]+',old))
 head=' '.join(words[:9]); tail=' '.join(words[-10:])
 ret={}
 for prefix,s,scale in [('H',head,1.),('T',tail,.5),('A',' '.join(words),.32)]:
  for n in (2,3,4):
   for i in range(len(s)-n+1):ret[prefix+':'+s[i:i+n]]=scale
 for key in words:ret['w:'+key]=.6
 for a,b in zip(words,words[1:]):ret['b:'+a+' '+b]=.75
 ret['quote_ratio']=1.-min(1.,len(visible)/max(1,len(q)))
 ret['reused_words']=len(prev.intersection(words))/max(1,len(prev))
 ret['right_delimiter']=1. if re.search('[:،;,؛]',visible) else 0.
 return ret
H=FeatureHasher(n_features=8192,input_type='dict',alternate_sign=True)
def vect(ps):return H.transform(features(old,q) for _,old,a,b in ps for q in (a,b))
def mkcut(v):
 best=[]
 for t in np.r_[np.arange(-1,4.01,.1),10]:
  y=(v>=t); f=int(y[1::2].sum());g=int(y[::2].sum())
  best.append(((f,-g,-t),float(t),{'tp':g,'fp':f,'pairs':len(v)//2}))
 return min(best)[1:]
def met(y):
 return {'accepted_switch':int(y[::2].sum()),'false_on_hold':int(y[1::2].sum()),
         'both_correct':int((y[::2]&~y[1::2]).sum()),'pairs':len(y)//2}
def main():
 train,dev=gen(TRAIN,False),gen(DEV,True)
 lines=[q.split('^') for q in (R/'minimal.tsv').read_text().splitlines() if q and not q.startswith('#')]
 test=[(l,old,a,b) for id,l,bt,nt,old,a,b in lines]
 static={norm(q) for _,_,a,b in train for q in (a,b)}
 assert not static&{norm(q) for _,_,a,b in dev+test for q in (a,b)}
 assert all(a!=b for _,_,a,b in test)
 assert features('something','"new request"') != features('something','new request')
 x,d,t=vect(train),vect(dev),vect(test)
 y=np.tile([1,0],len(train))
 report={'train_pairs':len(train),'development_pairs':len(dev),'models':{}}
 pred={}
 for name,paired in [('pointwise',False),('contrast',True)]:
  dx=x[::2]-x[1::2]
  xx=vstack([x,dx,-dx]).tocsr() if paired else x
  yy=np.r_[y,np.ones(len(train)),np.zeros(len(train))] if paired else y
  ww=np.r_[np.ones(len(y)),np.full(2*len(train),.7)] if paired else np.ones(len(y))
  reg=LogisticRegression(C=.3,solver='liblinear',random_state=11).fit(xx,yy,sample_weight=ww)
  w=reg.coef_[0]; b=float(reg.intercept_[0]); scale=float(np.abs(w).max()/127)
  qw=np.rint(w/scale).astype(np.int8); quant=qw.astype(np.float64)*scale
  cut,dm=mkcut(d@w+b)
  tf=t@w+b>=cut; tq=t@quant+b>=cut
  pred[name]=tq
  report['models'][name]={'cut':cut,'dev':dm,'test':met(tq),'fp64':met(tf),'parity':int((tf==tq).sum()),
    'packed_coefficient_bytes':qw.nbytes,'correctly_ordered_pairs':int(((t@quant+b)[::2]>(t@quant+b)[1::2]).sum()),
    'per_language':{lng:met(np.concatenate([tq[i*2:i*2+2] for i,r in enumerate(test) if r[0]==lng])) for lng in ('ar','en')}}
  np.savez_compressed(R/(name+'-switch-int8.npz'),coeff=qw,scale=scale,bias=b,threshold=cut)
 out=[]
 for i,(ident,lng,base,new,old,a,b) in enumerate(lines):
  for j,msg in enumerate((a,b)):
   out.append('\t'.join([ident,lng,'switch' if j==0 else 'hold',new if j==0 else base,old,msg,
        str(int(pred['pointwise'][i*2+j])),str(int(pred['contrast'][i*2+j]))]))
 (R/'decisions.tsv').write_text('\n'.join(out)+'\n')
 (R/'metrics.json').write_text(json.dumps(report,indent=2)+'\n')
 print(json.dumps(report,indent=2))
if __name__=='__main__':main()
