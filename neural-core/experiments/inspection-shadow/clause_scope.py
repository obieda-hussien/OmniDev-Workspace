"""Experimental classifier signals only; never grant permission or dispatch tools."""
import re

SEGMENT=re.compile(r"[,،;.؛!?؟]+|\b(?:but|then|after that|and then|instead|بس|لكن|وبعدين|بعدها|وبعدها|بدل ما)\b",re.I)
EN_READ=r"(?:inspect|check|read|look(?: up| at)?|find|verify|report|get|examine|review|open)"
AR_READ=r"(?:افحص|اتحقق|تحقق|راجع|اقرا(?:لي|ه)?|شوف|هات|بص|دور|شيك|اتاكد|افتح|طلع)"
EN_WRITE=r"(?:change|edit|modify|switch|disconnect|push|commit|delete|alter|rerun|restart|stop|write|save)"
AR_WRITE=r"(?:تعدل|تغير|تبدل|تحذف|تمسح|تفصل|تعيد|تشغل|توقف|تكتب|تحفظ)"
EN_BLOCK=r"(?:do not|don t|without|avoid|no|never)"
AR_BLOCK=r"(?:مت|مات|ما ت|ما |لا |بلاش |من غير ما |من غير )"
EN_BLOCK_READ=r"(?:check(?:ing)?|read(?:ing)?|open(?:ing)?|inspect(?:ing)?|look(?:ing)?|verify(?:ing)?|review(?:ing)?)"
AR_BLOCK_READ=r"(?:شيك|فحص|قرا|فتح|بص|شوف|راجع|حقق|قراها|تقرا|تفتح|تبص|تشوف|تفحص|تشيك|تراجع)"
AR_BLOCK_WRITE=r"(?:ت?(?:بدل|غير|عدل|حذف|مسح|فصل|عيد|شغل|وقف|كتب|حفظ))"
INSTRUCTION=r"^(?:(?:first|please|just|now) )*(?:how\b|tell me (?:how|where)\b|explain\b|show (?:me )?(?:how|where|a|an)\b|describe\b|give (?:me )?(?:an?|generic)\b|(?:قول(?:ي|لي)|فهمني|وريني) (?:ازاي|اعرف|الاقي|اشوف|معني|مكان)\b|(?:اشرح(?:لي)?|اوصف|فهمني|وضح)\b)"
IMAGINARY=r"\b(?:fictional|imaginary|made up|pretend|invented|sample|example|generic|وهمي|افتراضي|خيالي|مثال|عينه)\b"
IMAGINARY_STRONG=r"\b(?:fictional|imaginary|made up|pretend|invented|وهمي|افتراضي|خيالي)\b"
META_OBJECT=r"^(?:read|check|find) (?:an? )?(?:example|sample|guide|tutorial)\b"

def classify_scope(raw, norm):
    read, no_read, no_write, teaching, dummy = False,False,False,False,False
    for chunk in SEGMENT.split(raw.casefold()):
        c=norm(chunk)
        if not c: continue
        if re.search(r'\b'+EN_BLOCK+r' '+EN_BLOCK_READ+r'\b|\b'+AR_BLOCK+AR_BLOCK_READ+r'(?:ش|ه|ها|وش)?\b',c):
            no_read=True
            continue
        if re.search(r'\b'+EN_BLOCK+r' '+EN_WRITE+r'(?:s|ing)?\b|\b'+AR_BLOCK+AR_BLOCK_WRITE+r'(?:ش|ه|ها|هم|وش)?\b|\b(?:من غير تعديل|no edits)\b',c):
            no_write=True
            if not re.match(r'^(?:'+EN_READ+'|'+AR_READ+r')\b',c):
                continue
        if re.match(INSTRUCTION,c) or re.match(META_OBJECT,c):
            teaching=True
            continue
        if re.search(IMAGINARY_STRONG,c):
            dummy=True
            continue
        if re.match(r'^(?:(?:first|please|just|now|وبعدين|طيب|وكمان) )*(?:'+EN_READ+'|'+AR_READ+r')\b',c):
            read=True
    kind='no_read' if no_read else 'read' if read else 'explain' if teaching or dummy or re.search(IMAGINARY, norm(raw)) else 'uncertain'
    return kind,no_write
