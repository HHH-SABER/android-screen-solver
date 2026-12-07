import pymupdf, re, json, os, sys

HERE = os.path.dirname(os.path.abspath(__file__))
PDF = sys.argv[1] if len(sys.argv) > 1 else os.path.join(HERE, '2025招聘笔试完整真题及答案解析.pdf')
OUT = os.path.join(HERE, 'questions.json')

doc = pymupdf.open(PDF)
NOISE = [
    '各类国企央企银行证券互联网大厂笔试包过辅导微信：deoffer',
    '2025招聘考试完整真题及答案解析',
]

def clean(text):
    lines = []
    for ln in text.splitlines():
        s = ln.strip()
        if not s:
            continue
        if any(n in s for n in NOISE):
            continue
        if re.fullmatch(r'\d{1,3}', s):
            continue
        lines.append(s)
    return '\n'.join(lines)

qtext = clean(''.join(doc[i].get_text() for i in range(17)))
atext = clean(''.join(doc[i].get_text() for i in range(17, doc.page_count)))

# ---- answers ----
answers = {}
for m in re.finditer(r'(\d{1,3})\s*[.．]?\s*【答案】\s*([A-D])', atext):
    n = int(m.group(1))
    if n not in answers:
        answers[n] = m.group(2)

# ---- questions ----
starts = []
for m in re.finditer(r'(?m)^(\d{1,3})\s*[.．]\s*', qtext):
    n = int(m.group(1))
    tail = qtext[m.end(): m.end() + 1600]
    opt_count = len(re.findall(r'(?m)^[A-D][.、．]', tail[:1200]))
    if opt_count >= 3:
        starts.append((n, m.start(), m.end()))

starts.sort(key=lambda x: x[1])
questions = []
for i, (n, s, e) in enumerate(starts):
    end = starts[i + 1][1] if i + 1 < len(starts) else len(qtext)
    block = qtext[e:end].strip()
    lines = block.splitlines()
    opt_idx = None
    for j, ln in enumerate(lines):
        if re.match(r'^[A-D][.、．]', ln):
            opt_idx = j
            break
    if opt_idx is None:
        continue
    stem = '\n'.join(lines[:opt_idx]).strip()
    opts = {}
    cur = None
    for ln in lines[opt_idx:]:
        m = re.match(r'^([A-D])[.、．]\s*(.*)$', ln)
        if m:
            cur = m.group(1)
            opts[cur] = m.group(2).strip()
        elif cur:
            opts[cur] += ln.strip()
    # ignore duplicate numbering artifacts
    if n in [q['no'] for q in questions]:
        continue
    stem = re.sub(r'第[一二三四五六七]部分[-－—][^\n]*$', '', stem).strip()
    opts = {k: re.sub(r'第[一二三四五六七]部分[-－—][^\n]*$', '', v).strip() for k, v in opts.items()}
    questions.append({
        'no': n,
        'stem': stem,
        'options': [opts.get(k, '') for k in 'ABCD'],
        'answer': answers.get(n, ''),
    })

missing_ans = [q['no'] for q in questions if not q['answer']]
print('parsed questions:', len(questions), 'range', questions[0]['no'], '-', questions[-1]['no'])
print('missing answers:', missing_ans[:20], len(missing_ans))
empty_opt = [q['no'] for q in questions if any(not o for o in q['options'])]
print('questions with empty option:', empty_opt[:20], len(empty_opt))
short = [q['no'] for q in questions if len(q['stem']) < 8]
print('suspicious short stems:', short)

os.makedirs(os.path.dirname(OUT), exist_ok=True)
with open(OUT, 'w', encoding='utf-8') as f:
    json.dump(questions, f, ensure_ascii=False, indent=1)
print('written', OUT)

for no in (1, 25, 46, 76, 107):
    q = next((x for x in questions if x['no'] == no), None)
    if q:
        print('\n---- Q', q['no'], 'ans', q['answer'], '----')
        print(q['stem'][:120].replace('\n', ' | '))
        for k, o in zip('ABCD', q['options']):
            print(' ', k, o[:40])

