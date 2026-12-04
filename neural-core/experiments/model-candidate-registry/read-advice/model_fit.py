"""Offline recommendation only for eight read-only operations. No tool is executed."""
from pathlib import Path
import re,json,unicodedata,csv
import numpy as np
from sklearn.feature_extraction import FeatureHasher
from sklearn.linear_model import LogisticRegression
D=Path(__file__).resolve().parent
OPS={
'git_manager/status':(['حالة git والملفات المتغيره','git status والملفات الجديده','حالة الريبو دلوقتي','حالة الفرع والملفات'],['working tree status','untracked files in the repo','pending files in Git','git status']),
'git_manager/diff':(['اختلاف الكود قبل وبعد','الفروق ما بين النسختين git','git diff في الملف','تفاصيل تعديلات الملف'],['git diff for the workspace','changed lines in the repo','diff between git revisions','show git file changes']),
'git_manager/log':(['سجل git القديم','آخر commits في الريبو','تاريخ الكوميتات','سجل التغييرات اللي اتعملها كوميت'],['git log and commits','recent commit history','commits from this repository','git history']),
'task_manager/list':(['قائمة المهام المفتوحة','التاسكات المتبقيه','لستة التاسكات عندي','قائمة المطلوب اعمله'],['pending task list','my outstanding todos','all tasks in the planner','remaining chores']),
'web_search':(['البحث علي النت عن الرسم','نتايج بحث الويب عن الكتب','معلومات من الإنترنت عن الزراعة','مقالات عامة على الويب'],['web search for cooking','public results on the web','look up the history of a tournament','search online for tutorials']),
'fetch_page':(['محتوى الصفحة على https://example.net','قراءة رابط المقال https://example.net','فتح الرابط https://example.com','النص في صفحة https://example.net'],['open the URL https://example.net','read the page https://example.org','fetch this article https://example.net','page title at https://example.org']),
'list_chat_sessions':(['قائمة جلسات الشات','عناوين السشنز اللي فاتت','سيزونز الشات اللي عندي','جلسات المحادثة المحفوظة'],['list saved chat sessions','chat session titles','names of archived conversations','saved conversation list']),
'search_messages':(['البحث داخل الرسائل','دور في الشاتات القديمه علي السفر','البحث عن كلمة في الرسائل','الرسالة القديمة اللي فيها كلمة القطار'],['search older messages for travel','look up a word in conversation history','search chat messages for pottery','find mentions of skiing in my chat history'])}
YES=[['محتاجك تعمل ده دلوقتي: {}','وريني {}','ممكن تنفذ {}','عايز النتيجة الفعلية: {}','هات {}'],
     ['Run this read-only lookup now: {}','Show me {}','Please actually look up {}','I need the result for {}','Fetch the current result: {}']]
NO=[['اشرح يعني إيه {}','متشغلش الأداة دي، أنا بس بسأل عن {}','ده مثال مش طلب: «{}»','هنعمل ده بعدين: {}','قول لي إزاي أعمل {} بنفسي'],
    ['Explain what {} means','Do not run {}','This is only an example: “{}”','Later we might do this: {}','Explain how I can do {} myself']]
DY=[['عايز أشوف ناتج {} كده','شغّل ده ووريني اللي طلع: {}'],['Show the actual results of {}','Please perform the lookup for {}']]
DN=[['بعيدًا عن التنفيذ، إيه فايدة {}؟','آخر حاجه ذكروها كانت «{}» مش مهمة دلوقتي'],['What purpose does {} serve, without doing it?','In the tutorial they mentioned {}, not a request.']]
QU=re.compile(r'«[^»]*(?:»|$)|“[^”]*(?:”|$)|"[^"]*(?:"|$)|`[^`]*(?:`|$)')
def norm(q):
 q=unicodedata.normalize('NFKC',q).casefold().translate(str.maketrans('أإآٱىة','اااايه'))
 return ' '.join(re.findall(r'[^\W_]+',q))
def feat(q,mask):
 v=QU.sub(' ',q) if mask else q
 a=norm(v); ws=a.split()
 result={'h:'+w:.8 for w in ws[:6]}|{'w:'+w:1. for w in ws}
 for k,s,sc in [('a',a,.5),('p',' '.join(ws[:7]),.8)]:
  for n in (2,3,4):
   for i in range(len(s)-n+1):result[k+':'+s[i:i+n]]=sc
 result['quoted_chars']=1-len(v)/max(1,len(q))
 return result
def dataset(dev):
 out=[]; yes,no=(DY,DN) if dev else (YES,NO)
 for k,langs in OPS.items():
  for li,phrases in enumerate(langs):
   for p in phrases[-1:] if dev else phrases[:-1]:
    for a,b in zip(yes[li],no[li]):
     out.extend([(a.format(p),k),(b.format(p),'NONE')])
 return out
def main():
 tr,dev=dataset(False),dataset(True)
 rows=[l.split('^') for l in (D/'cases.tsv').read_text().splitlines() if l and not l.startswith('#')]
 x=[p for _,__,a,b in rows for p in (a,b)];labels=[p for _,k,__,___ in rows for p in (k,'NONE')]
 assert not {norm(a) for a,_ in tr}&{norm(a) for a in x+[d for d,_ in dev]}
 H=FeatureHasher(n_features=4096,input_type='dict')
 report={'train':len(tr),'dev':len(dev),'arms':{}}
 out=[]
 mt={}
 for name,mask in [('raw',False),('scoped',True)]:
  fe=lambda ts:H.transform(feat(q,mask) for q in ts)
  v=fe([q for q,_ in tr]); y=[z for _,z in tr]
  rank=LogisticRegression(C=1.5,solver='lbfgs',max_iter=400).fit(v,y)
  scores=lambda W,B,ts:fe(ts)@W.T+B
  w=rank.coef_;b=rank.intercept_; scale=np.max(np.abs(w),axis=1)/127; i8=np.rint(w/scale[:,None]).astype(np.int8)
  dv=scores(w,b,[a for a,_ in dev]); dk=np.array([a for _,a in dev])
  def pick(v,t):
   s=np.argsort(-v,axis=1,kind='stable')
   p=rank.classes_[s[:,0]].copy()
   p[v[np.arange(len(v)),s[:,0]]-v[np.arange(len(v)),s[:,1]]<t]='NONE'
   return p
  def counts(p,k):
   return dict(correct=int(((p==k)&(k!='NONE')).sum()),wrong=int(((p!=k)&(p!='NONE')&(k!='NONE')).sum()),false=int(((p!='NONE')&(k=='NONE')).sum()))
  best=[]
  for t in np.r_[np.arange(0,3.01,.1),12]:
   m=counts(pick(dv,t),dk);best.append(((m['wrong']+m['false'],-m['correct'],-t),float(t),m))
  _,t,dm=min(best)
  p=pick(scores(i8*scale[:,None],b,x),t); pf=pick(scores(w,b,x),t)
  report['arms'][name]={'cut':t,'development':dm,'test':counts(p,np.array(labels)),
    'ar':counts(p[:32],np.array(labels)[:32]),'en':counts(p[32:],np.array(labels)[32:]),
    'parity':int((p==pf).sum()),'coefficient_bytes':i8.nbytes,
    'both':int(((p[::2]==np.array(labels)[::2])&(p[1::2]=='NONE')).sum())}
  np.savez_compressed(D/(name+'-int8.npz'),coef=i8,scale=scale,bias=b,labels=rank.classes_,threshold=t)
  mt[name]=p
 for i,(id,k,yes,no) in enumerate(rows):
  out.extend([[id,k,yes,mt['raw'][2*i],mt['scoped'][2*i]],[id,'NONE',no,mt['raw'][2*i+1],mt['scoped'][2*i+1]]])
 with (D/'predictions.tsv').open('w') as f:csv.writer(f,delimiter='\t',lineterminator='\n',quoting=csv.QUOTE_NONE).writerows(out)
 (D/'fit.json').write_text(json.dumps(report,indent=2)+'\n')
 print(json.dumps(report,indent=2))
if __name__=='__main__':main()
