# -*- coding: utf-8 -*-
"""把 logcat 里的出答案记录与 marks.log 的题目时间对齐，逐题判分。"""
import json, re, os, sys, time, datetime

DIR = r'E:\+\安卓识屏答题\模拟考试'

def parse_log_time(s):
    # 12-02 04:13:06.940
    dt = datetime.datetime.strptime('2026-' + s, '%Y-%m-%d %H:%M:%S.%f')
    return int(dt.timestamp() * 1000)

def main():
    logpath = sys.argv[1]
    out_jsonl = os.path.join(DIR, 'result_cont.jsonl')
    answers = []
    rx_ans = re.compile(r'^(\d\d-\d\d \d\d:\d\d:\d\d\.\d+).*apply SHOW_BUBBLE_LETTERS letters=([A-Z]+|NONE)')
    rx_trig = re.compile(r'^(\d\d-\d\d \d\d:\d\d:\d\d\.\d+).*continuous trigger settled=(\d+)ms')
    triggers = []
    with open(logpath, encoding='utf-8', errors='ignore') as f:
        for line in f:
            line = line.rstrip('\n')
            m = rx_ans.search(line)
            if m:
                t = parse_log_time(m.group(1))
                answers.append({'t': t, 'letters': m.group(2)})
                continue
            m = rx_trig.search(line)
            if m:
                triggers.append({'t': parse_log_time(m.group(1)), 'settled': int(m.group(2))})

    shows = []
    with open(os.path.join(DIR, 'marks.log'), encoding='utf-8') as f:
        for line in f:
            try:
                rec = json.loads(line)
            except Exception:
                continue
            if rec.get('ev') == 'show':
                shows.append(rec)
    shows.sort(key=lambda r: r['recv'])

    qs = json.load(open(os.path.join(DIR, 'questions.json'), encoding='utf-8'))
    by_no = {str(q['no']): q for q in qs}

    # 每题只取第一次答案
    rows = []
    seen = set()
    for a in answers:
        cur = None
        for s in shows:
            if s['recv'] <= a['t']:
                cur = s
            else:
                break
        if cur is None:
            continue
        no = str(cur['q'])
        if no in seen:
            continue
        seen.add(no)
        q = by_no.get(no)
        key = (q or {}).get('answer', '')
        rows.append({
            'no': no, 'i': cur['i'], 'show_ms': cur['recv'], 'answer_ms': a['t'],
            'elapsed_s': round((a['t'] - cur['recv']) / 1000.0, 1),
            'letters': a['letters'], 'key': key,
            'correct': a['letters'].strip().upper() == str(key).strip().upper(),
            'stem': (q or {}).get('stem', '')[:40],
        })

    with open(out_jsonl, 'w', encoding='utf-8') as f:
        for r in rows:
            f.write(json.dumps(r, ensure_ascii=False) + '\n')

    n = len(rows)
    ok = sum(1 for r in rows if r['correct'])
    lat = [r['elapsed_s'] for r in rows if r['letters'] != 'NONE']
    print('题目数(已作答)=%d 正确=%d 正确率=%.1f%%' % (n, ok, (ok * 100.0 / n) if n else 0))
    if lat:
        lat_sorted = sorted(lat)
        print('出答案耗时: 最短 %.1fs 中位 %.1fs 平均 %.1fs 最长 %.1fs' % (
            lat_sorted[0], lat_sorted[len(lat_sorted)//2], sum(lat)/len(lat), lat_sorted[-1]))
    print('--- 逐题 ---')
    for r in rows:
        print('Q%-3s %s 用时%5.1fs %s' % (r['no'], '✅' if r['correct'] else '❌',
                                          r['elapsed_s'], r['letters'] + ' / 答案' + str(r['key'])))

if __name__ == '__main__':
    main()