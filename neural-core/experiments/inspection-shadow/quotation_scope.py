"""Quoted language is evidence, not a read request; offline classifier only."""
import re
from clause_scope import classify_scope, SEGMENT, EN_READ, AR_READ

_QUOTES = (
    (chr(96)*3, chr(96)*3), (chr(96), chr(96)),
    ('“','”'), ('«','»'), ('‘','’'), ('"', '"'),
)
def mask_quoted(text):
    parts=[]; i=0; found=False
    while i<len(text):
        pair=next((pair for pair in _QUOTES if text.startswith(pair[0],i)),None)
        if pair is None:
            parts.append(text[i]); i+=1; continue
        a,b=pair
        end=text.find(b,i+len(a))
        if end==-1:
            # A dangling opening marker is treated as ambiguous, not an active command.
            return ''.join(parts), True, False
        parts.append(' QUOTEDSPAN ')
        i=end+len(b); found=True
    return ''.join(parts), found, True

_EXAMINE_LANGUAGE=re.compile(r"(?u)\b(?:check|review|read|read aloud|راجع|اقرا) (?:this|the|دي|ده|الجمله|الفقره|العباره|املاء|نحو|صياغه)\b.*\b(?:spelling|grammar|sentence|paragraph|aloud|بصوت|لغويا|املاء|صياغه|نحو|مفعول)\b|\b(?:read aloud|اقرا.{0,30}بصوت)\b")
_ERRAND_LATER=re.compile(r"^(?:if (?:i (?:later |ever )?(?:ask|wanted)|you were|someone (?:says|asks)|.+ were)|tomorrow.{0,100}(?:might|may)|(?:لو|اذا) (?:طلبت|كنت|كان(?:ت)?|حد قال)|بكره.{0,100}(?:ممكن|هاطلب))\b")
_META=re.compile(r"^(?:translate|rewrite|paraphrase|give.*example|write (?:a |an )?(?:sample|example)|what does|what did|ترجم|عيد صياغ[ةه]|اعيد صياغ[ةه]|يعني ايه|اكتب (?:برومبت|مثال))\b|\b(?:only want (?:a )?(?:wording|instructions)|دي نحو بس|كسوال مودب|اقتراح صياغه بس|جاوب كفرضيه|in the phrase)\b")
_CONDITIONAL_NOW=re.compile(r"^(?:if (?:possible|the (?:phone|device) is (?:reachable|available))|(?:لو|اذا) (?:تقدر|الجهاز متاح))(?:[,، ]+)\s*",re.I)
_SOFT_NO=re.compile(r"\b(?:rather you didn t|would prefer (?:that )?you not|not asking you to|don t actually need|مش عايز فحص|مش محتاج.{0,35}نفسها|افضل انك ما|متنفذوش)\b")
_READ_REQUEST=re.compile(r"^(?:please )?(?:"+EN_READ+"|"+AR_READ+r")\b")

def scoped_with_quotes(raw,norm):
    masked,had,closed=mask_quoted(raw)
    if not closed:
        return 'uncertain',False
    normalized=norm(masked)
    if _ERRAND_LATER.search(normalized):
        return 'explain',False
    # Present-contingent requests are classified as read intent only for an
    # explicit main command. The actual condition remains unverified here.
    clean=_CONDITIONAL_NOW.sub('',masked.strip(),count=1)
    kind,write=classify_scope(clean,norm)
    filtered=[]
    for segment in SEGMENT.split(clean):
        n=norm(segment)
        if _EXAMINE_LANGUAGE.search(n) or _META.search(n) or _SOFT_NO.search(n):
            continue
        filtered.append(segment)
    if len(filtered)!=len(SEGMENT.split(clean)):
        actual,write2=classify_scope('; '.join(filtered),norm)
        if actual=='read' and not _SOFT_NO.search(normalized):
            return actual,write or write2
        return 'explain',write or write2
    if had and kind=='uncertain' and not _READ_REQUEST.search(norm(clean)):
        return 'explain',write
    return kind,write
