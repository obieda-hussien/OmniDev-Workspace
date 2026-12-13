"""Offline shadow comparison; no app code calls this entry point."""
import argparse, collections, csv, hashlib, itertools, json, pathlib, re, subprocess, tempfile, unicodedata
import numpy as np
from scipy import sparse
from sklearn.feature_extraction.text import HashingVectorizer
from sklearn.linear_model import LogisticRegression

HERE = pathlib.Path(__file__).resolve().parent
PIN = '746949647752b4bd605fcef6661f60a0d8f90486'
parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument('repo', type=pathlib.Path, help='Full OmniDev Git checkout with the frozen training commit')
parser.add_argument('--baseline', default='HEAD', help='Committed app revision to compare against')
parser.add_argument('--output', type=pathlib.Path, help='New or empty directory for synthetic diagnostics (default: new temp directory)')
args = parser.parse_args()
repo = args.repo.resolve()
def git(*args):
    return subprocess.check_output(['git','-C',str(repo),*args], text=True, encoding='utf-8')
baseline = git('rev-parse', '--verify', '--end-of-options', args.baseline+'^{commit}').strip()
git('cat-file','-e',PIN+'^{commit}')
OUT=args.output.resolve() if args.output else pathlib.Path(tempfile.mkdtemp(prefix='omni-inspection-shadow-'))
if args.output:
    OUT.mkdir(parents=True,exist_ok=True)
    if any(OUT.iterdir()):
        parser.error('--output must be empty')
print('baseline:', baseline, 'frozen training:', PIN, 'output:', OUT)
def rows(s):
    return list(csv.DictReader(s.splitlines(),delimiter='\t'))
def norm(s):
    s=unicodedata.normalize('NFKC',s).casefold().translate(str.maketrans('أإآٱىة','اااايه'))
    return ' '.join(re.findall(r'[^\W_]+', ''.join(c for c in s if c!='ـ' and not unicodedata.category(c).startswith('M'))))
pairs=rows((HERE/'pairs.tsv').read_text())
data_root='neural-core/fixtures/'
source={name:rows(git('show',PIN+':'+data_root+name)) for name in (
'context-inspection/examples.tsv','context-inspection/contrast-training.tsv','text-intents.tsv',
'massive-refusal/corpus.tsv','context-inspection/family-holdout.tsv')}
family=collections.defaultdict(list)
seen={norm(r['text']) for seq in source.values() for r in seq}
for r in pairs:
    family[r['family']].append((r['split'],r['locale']))
    for k in ('positive','negative'):
        n=norm(r[k]); assert n and n not in seen, (r,k); seen.add(n)
assert all(len(v)==2 and v[0][0]==v[1][0] and {x[1] for x in v}=={'arz','en'} for v in family.values())
def flatten(rs):
    return [(r[k],i) for r in rs for k,i in [('positive',1),('negative',0)]]
old=[]
for name,seq in source.items():
    for r in seq:
        if r.get('split')!='train': continue
        if name.endswith('text-intents.tsv'):
            old.append((r['text'],int(r['label'] in {'device','repository','build'})))
        elif name.endswith('/corpus.tsv'):
            if r['expected_domain'] in {'-','chat'}: old.append((r['text'],0))
        else: old.append((r['text'],int(r['label'])))
training=[r for r in pairs if r['split']=='train']
dev=[r for r in pairs if r['split']=='dev']
holdout=[r for r in pairs if r['split']=='holdout']
registry=[]
for r in [*dev,*holdout]:
    registry.append((r['split'],r['family'],r['locale'],r['positive'],r['negative']))
for (f,l),group in itertools.groupby(source['context-inspection/family-holdout.tsv'], key=lambda r:(r['family'],r['locale'])):
    g={r['label']:r['text'] for r in group}; assert set(g)=={'0','1'}
    registry.append(('existing',f,l,g['1'],g['0']))
assert len(registry)==len({r[:3] for r in registry})

stress=[dict(zip(('split','family','locale','positive','negative'),x.split('|'))) for x in
        (HERE/'intent-pairs.psv').read_text().splitlines()]
groups=collections.defaultdict(set)
for row in stress:
    assert row['family'] not in family
    groups[row['family']].add((row['split'],row['locale']))
    for k in ('positive','negative'):
        n=norm(row[k]); assert n and n not in seen,(row,k); seen.add(n)
assert len(stress)==2*len(groups)
assert all(len(x)==2 and len({y[0] for y in x})==1 and {y[1] for y in x}=={'arz','en'} for x in groups.values())
for row in stress:
    if row['split']=='fresh':
        registry.append(tuple(row[k] for k in ('split','family','locale','positive','negative')))

# Add frozen authored compound holdout.
for section in ('compound','boundary','quotation'):
    for line in (HERE/(section+'.psv')).read_text().splitlines():
        l,f,p,n=line.split('|')
        for sentence in (p,n):
            key=norm(sentence); assert key and key not in seen,(f,l); seen.add(key)
        registry.append((section,f,l,p,n))
assert len(registry)==len({r[:3] for r in registry})

# Evaluate shipped Java exactly from Git, not locally edited files.
java_sha_paths=['scripts/evaluate_context_inspection.sh','app/src/main/java/com/omnidev/workspace/domain/engine/BundledDecisionModels.java']
java_sha_paths+=git('ls-tree','-r','--name-only',baseline,'neural-core','app/src/main/java/com/omnidev/workspace/domain/neural/ContractInspection.java').splitlines()
with tempfile.TemporaryDirectory(prefix='omni-c3-') as tmp:
    t=pathlib.Path(tmp)
    keep=[p for p in java_sha_paths if p.startswith(('app/src/main/java/', 'neural-core/src/main/java/','neural-core/checkpoints/')) and p.endswith('.java') or p in java_sha_paths[:2]]
    for p in keep:
        out=t/p; out.parent.mkdir(parents=True,exist_ok=True); out.write_text(git('show',baseline+':'+p),encoding='utf-8')
    fixture=t/'eval.tsv'
    with fixture.open('w',encoding='utf-8',newline='') as f:
        w=csv.writer(f,delimiter='\t',lineterminator='\n'); w.writerow(('split','label','text'))
        for i,(_,_,_,p,n) in enumerate(registry): w.writerows([(str(i),1,p),(str(i),0,n)])
    result=subprocess.run(['bash','scripts/evaluate_context_inspection.sh',str(fixture)],cwd=t,check=True,capture_output=True,text=True)
    java={int(i):(int(tp),int(fp)) for i,tp,fn,fp,tn in re.findall(r'^(\d+) TP=(\d) FN=(\d) FP=(\d) TN=(\d)$',result.stdout,re.M)}
    assert len(java)==len(registry)

# Identical random-free features and optimizer. The last variant additionally learns
# to rank the action request above its matched explanation via signed differences.
def features(texts):
    return vector.transform([norm(t) for t in texts])
vector=HashingVectorizer(analyzer='char',ngram_range=(3,5),n_features=8192,alternate_sign=True,norm='l2',lowercase=False)
def xy(rows):
    return features([x for x,y in rows]),np.asarray([y for x,y in rows])
def train(extra,rank):
    X,y=xy(old+extra)
    # Align total class mass, then apply pair ranking loss weighted at one row per pair.
    w=np.asarray([len(y)/(2*np.count_nonzero(y==v)) for v in y])
    if rank:
        p,n=[features([r[k] for r in training]) for k in ('positive','negative')]
        delta=p-n
        X=sparse.vstack([X,delta,-delta]).tocsr()
        y=np.concatenate([y,np.ones(len(training),dtype=int),np.zeros(len(training),dtype=int)])
        w=np.concatenate([w,np.full(2*len(training),0.5)])
    m=LogisticRegression(C=8,l1_ratio=0,solver='liblinear',random_state=37,max_iter=1000).fit(X,y,sample_weight=w)
    devscores=m.decision_function(features([r['negative'] for r in dev]))
    # One rule fixed before scoring, including for the control; no holdout tuning.
    cutoff=max(0.,float(devscores.max())+1e-9)
    return m, cutoff

predictions={}
weights={}
for name,extra,rank in [('linear_control',[],False),('extra_rows',flatten(training),False),('pair_loss',flatten(training),True)]:
    m,cut=train(extra,rank)
    weights[name]={'coef':m.coef_[0].tolist(),'bias':float(m.intercept_[0])-cut}
    pred=(m.decision_function(features([x for r in registry for x in r[3:]])) > cut).astype(int)
    predictions[name]=[(int(pred[i]),int(pred[i+1])) for i in range(0,len(pred),2)]
# Simulated per-tensor INT8 weights; vector computation still uses float.
for name,w in tuple(weights.items()):
    v=np.asarray(w['coef'])
    scale=max(np.abs(v))/127.
    qw=np.rint(v/scale).astype(np.int8)
    pred=(features([x for r in registry for x in r[3:]]) @ (qw.astype(float)*scale) + w['bias'] > 0).astype(int)
    predictions[name+'_int8']=[(int(pred[i]),int(pred[i+1])) for i in range(0,len(pred),2)]
    w['int8']={'scale':float(scale),'q':qw.tolist()}
predictions['shipped_java']=[java[i] for i in range(len(registry))]

# A separate veto predicts conflicting intent instead of adding domain words to the router.
# Calibrate a one-sided threshold so no calibration positive in either language is vetoed.
from sklearn.feature_extraction.text import TfidfVectorizer
train_stress=flatten([r for r in stress if r['split']=='train'])
dev_stress=flatten([r for r in stress if r['split']=='dev'])
intentvec=TfidfVectorizer(preprocessor=norm,ngram_range=(1,2),token_pattern=r"(?u)\b\w+\b")
vi=intentvec.fit_transform([x for x,y in train_stress])
vetom=LogisticRegression(C=3,l1_ratio=0,solver='liblinear',random_state=37).fit(vi,[1-y for x,y in train_stress])
vs=lambda texts: vetom.decision_function(intentvec.transform(texts))
vcut=max(0.,max(vs([x for x,y in dev_stress if y==1]))+1e-9)
veto=(vs([x for r in registry for x in r[3:]]) > vcut)
for base in ('pair_loss','shipped_java'):
    predictions[base+'_learned_veto']=[(int(a and not veto[2*i]),int(b and not veto[2*i+1]))
                                      for i,(a,b) in enumerate(predictions[base])]
# Human-readable baseline: recognize only explicit scope, not the word "not" on its own.
explicit=re.compile(r"\b(?:do not|don t|without) (?:checking|reading|opening|inspecting|running|check|read|open|inspect|run)\b|\b(?:leave my|only tell me how|i will check|using a made up|using pretend|fictional|imaginary)\b|(?:متشيكش|متفتحش|متقراش|متشغلوش|من غير ما (?:تبص|تشوف|تقرا|تفتح|تفحص)|بنفسي|وهمي|افتراضي)",re.I)
for base in ('pair_loss','shipped_java'):
    predictions[base+'_literal_veto']=[tuple(int(v and not explicit.search(norm(s))) for v,s in zip(p,r[3:]))
                                       for p,r in zip(predictions[base],registry)]
(OUT/'veto_weights.json').write_text(json.dumps({'terms':intentvec.get_feature_names_out().tolist(),
    'idf':intentvec.idf_.tolist(),'coef':vetom.coef_[0].tolist(),
    'bias':float(vetom.intercept_[0])-vcut},ensure_ascii=False)+'\n')

from clause_scope import classify_scope
scopes=[tuple(classify_scope(x,norm) for x in r[3:]) for r in registry]
# Never add an inspection recommendation that the ungated router did not already produce.
def scoped(base,pair,prior):
    return tuple(int(b and (k=='read' or (k=='uncertain' and q))) for b,(k,w),q in zip(base,pair,prior))
for base in ('pair_loss','shipped_java'):
    predictions[base+'_scoped_veto']=[scoped(b,k,p) for b,k,p in zip(predictions[base],scopes,predictions[base+'_learned_veto'])]
    assert all(a<=b for va,vb in zip(predictions[base+'_scoped_veto'],predictions[base]) for a,b in zip(va,vb))
predictions['clause_signal_only']=[tuple(int(k=='read') for k,w in p) for p in scopes]
(OUT/'scope-audit.json').write_text(json.dumps([dict(split=r[0],family=r[1],locale=r[2],positive=ss[0],negative=ss[1]) for r,ss in zip(registry,scopes)],ensure_ascii=False,indent=2)+'\n')

from quotation_scope import scoped_with_quotes
quoted_scopes=[tuple(scoped_with_quotes(x,norm) for x in r[3:]) for r in registry]
for base in ('pair_loss','shipped_java'):
    predictions[base+'_quoted_veto']=[scoped(b,k,p) for b,k,p in zip(predictions[base],quoted_scopes,predictions[base+'_learned_veto'])]
    assert all(a<=b for va,vb in zip(predictions[base+'_quoted_veto'],predictions[base]) for a,b in zip(va,vb))
(OUT/'quotation-audit.json').write_text(json.dumps([dict(split=r[0],family=r[1],locale=r[2],negative=ss[1],positive=ss[0]) for r,ss in zip(registry,quoted_scopes)],ensure_ascii=False,indent=2)+'\n')

def summary(v):
    return {'pairs':len(v),'exact_pairs':sum(a==1 and b==0 for a,b in v),
            'correct_rows':sum(a+1-b for a,b in v),'TP':sum(a for a,b in v),'FP':sum(b for a,b in v),
            'all_positive':sum(a==b==1 for a,b in v),'all_negative':sum(a==b==0 for a,b in v)}
result={'training_commit':PIN,'baseline_commit':baseline,'fixture_sha256':hashlib.sha256((HERE/'pairs.tsv').read_bytes()).hexdigest(),
        'original_rows':len(old),'added_rows':len(flatten(training)),'dev_rows':len(flatten(dev)),'holdout_rows':len(flatten(holdout)),
        'metrics':{n:{s:{l:summary([p for i,p in enumerate(v) if registry[i][0]==s and (l=='all' or registry[i][2]==l)])
                        for l in ('all','arz','en')} for s in ('dev','holdout','existing','fresh','compound','boundary','quotation')} for n,v in predictions.items()},
        'predictions':[{**dict(zip(('split','family','locale','positive_text','negative_text'),r)),
                      **{n:v[i] for n,v in predictions.items()}} for i,r in enumerate(registry)]}
(OUT/'results.json').write_text(json.dumps(result,ensure_ascii=False,indent=2)+'\n')
(OUT/'experimental_weights.json').write_text(json.dumps(weights,separators=(',',':'))+'\n')
for s in ('quotation','boundary','compound','fresh','holdout','existing','dev'):
    for n,d in result['metrics'].items():
        print(s,n,*(f'{l}={m["exact_pairs"]}/{m["pairs"]} exact, {m["correct_rows"]}/{2*m["pairs"]} rows, FP={m["FP"]}' for l,m in d[s].items()))
