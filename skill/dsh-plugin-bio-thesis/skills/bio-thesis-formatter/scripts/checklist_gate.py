"""Fail-closed, evidence-bound delivery review for the complete 67-item checklist."""
from __future__ import annotations

import hashlib
import json
from dataclasses import asdict
from datetime import datetime
from pathlib import Path

RESOURCE = Path(__file__).resolve().parent.parent / 'resources' / 'self-check-67.json'
RESULTS = {'符合要求', '无', '已按要求修改'}
FINAL_RESULTS = {'符合要求', '无'}
PLACEHOLDERS = {'待核', '待确认', '未检查', '未验证', '待补', 'TODO', 'TBD', 'N/A', '-', '无', '已检查'}


def file_hash(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open('rb') as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b''):
            digest.update(chunk)
    return digest.hexdigest()


def _unique_object(pairs):
    result = {}
    for key, value in pairs:
        if key in result:
            raise ValueError(f'Duplicate JSON key: {key}')
        result[key] = value
    return result


def read_json(path: Path):
    with path.open(encoding='utf-8-sig') as stream:
        return json.load(stream, object_pairs_hook=_unique_object)


def evidence_paths(record_path):
    """Protect all evidence from report/template output aliases before any writes."""
    if not record_path:
        return []
    record_path = Path(record_path).resolve()
    record = read_json(record_path)
    if not isinstance(record, dict):
        raise ValueError('Review record must be a JSON object')
    paths = []
    for key in ('items', 'manual_review'):
        rows = record.get(key, [])
        if not isinstance(rows, list):
            raise ValueError(f'{key} must be a list')
        for row in rows:
            if not isinstance(row, dict):
                raise ValueError(f'{key} contains a non-object row')
            entries = row.get('evidence', [])
            if not isinstance(entries, list):
                raise ValueError('Evidence must be a list')
            for entry in entries:
                if isinstance(entry, dict) and isinstance(entry.get('path'), str) and entry['path'].strip():
                    path = Path(entry['path'])
                    paths.append(path if path.is_absolute() else record_path.parent / path)
    return paths


def load_catalog():
    catalog = read_json(RESOURCE)
    expected = [f'{prefix}-{i}' for prefix, total in
                [('Acad', 22), ('Layout', 9), ('Fig', 10), ('Ref', 9), ('Err', 17)]
                for i in range(1, total + 1)]
    if catalog.get('schema_version') != 1 or [r.get('id') for r in catalog.get('items', [])] != expected:
        raise ValueError('Checklist must contain all 67 original IDs in source order')
    if file_hash(RESOURCE.with_name('bio-thesis-self-check-67.docx')) != catalog.get('source_docx_sha256'):
        raise ValueError('Checklist source changed; rebuild and review its item mapping')
    if any(not _text(r.get('requirement')) for r in catalog['items']):
        raise ValueError('Checklist contains an empty requirement')
    return catalog


def review_context(args, stats, results):
    checks = [asdict(r) for r in results]
    encoded = json.dumps(checks, ensure_ascii=False, sort_keys=True).encode('utf-8')
    context = {'docx_sha256': stats['sha256'].lower(), 'automatic_checks_sha256': hashlib.sha256(encoded).hexdigest(),
               'checklist_sha256': file_hash(RESOURCE),
               'checker_sha256': file_hash(Path(__file__).with_name('audit_thesis_docx.py')),
               'gate_sha256': file_hash(Path(__file__))}
    context['bundled_scripts_sha256'] = {p.name: file_hash(p) for p in sorted(Path(__file__).parent.glob('*.py'))}
    context['bundled_presets_sha256'] = {p.name: file_hash(p) for p in sorted((RESOURCE.parent / 'presets').glob('*.json'))}
    for key in ('base_docx', 'template', 'profile_config'):
        value = getattr(args, key, None)
        context[key + '_sha256'] = file_hash(Path(value)) if value else None
    for key in ('preset', 'mode', 'review_stage', 'citation_style', 'genes', 'species', 'sensitive_names'):
        context[key] = getattr(args, key, None)
    return context


def make_template(context, catalog, manual_tasks):
    def blank(item_id, requirement):
        return {'id': item_id, 'requirement': requirement, 'checked': False, 'result': '',
                'final_result': '', 'scope': '', 'absence_reason': '', 'modification': '',
                'rechecked': False, 'reviewer': '', 'reviewer_type': '', 'reviewed_at': '', 'evidence': []}
    return {'schema_version': 1, 'context': context,
            'instructions': '逐项核查后填写。不要批量预填通过；机器不得冒充人工。已修改项须复查，未查项保持空白。',
            'items': [blank(r['id'], r['requirement']) for r in catalog['items']],
            'manual_review': [blank(r['id'], r['action']) for r in manual_tasks]}


def _text(value):
    return isinstance(value, str) and bool(value.strip()) and value.strip() not in PLACEHOLDERS


def _validate_row(row, required, record_dir: Path, *, human_required=False):
    problems = []
    if row.get('requirement') != required['requirement']:
        problems.append('检查要求与原清单不一致')
    if row.get('checked') is not True:
        problems.append('没有逐项打钩确认')
    result, final = row.get('result'), row.get('final_result')
    if result not in RESULTS:
        problems.append('结果须为符合要求、无或已按要求修改')
    if final not in FINAL_RESULTS:
        problems.append('最终复核结果必须为符合要求或无')
    if result in FINAL_RESULTS and final != result:
        problems.append('初始与最终结论不一致')
    if final == '无' and not _text(row.get('absence_reason')):
        problems.append('填写无时须说明全文核查范围及不存在的对象或问题')
    if result == '已按要求修改' and (row.get('rechecked') is not True or not _text(row.get('modification'))):
        problems.append('修改后未完成复查，或未说明改了什么')
    if not _text(row.get('scope')):
        problems.append('未说明实际检查范围')
    if not _text(row.get('reviewer')) or row.get('reviewer_type') not in {'machine', 'human'}:
        problems.append('缺少实际核查者及机器/人工身份')
    if human_required and row.get('reviewer_type') != 'human':
        problems.append('此人工复核项尚未由人核实，机器输出不能代签')
    try:
        when = datetime.fromisoformat(row.get('reviewed_at', '').replace('Z', '+00:00'))
        if when.tzinfo is None:
            raise ValueError('timezone required')
    except (ValueError, TypeError, AttributeError):
        problems.append('缺少有效核查时间及其时区')
    evidence = row.get('evidence')
    if not isinstance(evidence, list) or not evidence:
        problems.append('没有可核对的依据')
        evidence = []
    for entry in evidence:
        if not isinstance(entry, dict) or not all(_text(entry.get(k)) for k in ('path', 'location', 'observation', 'sha256')):
            problems.append('依据必须包含文件、位置、实际观察和SHA-256')
            continue
        file = Path(entry['path'])
        if not file.is_absolute():
            file = record_dir / file
        try:
            if not file.is_file() or file_hash(file) != entry['sha256'].lower():
                problems.append('依据文件缺失或已改变，需要重新核查')
        except OSError as exc:
            problems.append(f'无法读取依据文件：{exc}')
    return problems


def evaluate(record_path, context, catalog, manual_tasks, automatic_results, *, diagnostic_only=False):
    template = make_template(context, catalog, manual_tasks)
    errors = []
    record = {}
    record_dir = Path.cwd()
    if record_path:
        record_path = Path(record_path).resolve()
        record_dir = record_path.parent
        record = read_json(record_path)
        if not isinstance(record, dict):
            raise ValueError('Review record must be a JSON object')
        if record.get('schema_version') != 1:
            errors.append('自查记录格式版本不符')
        if record.get('context') != context:
            errors.append('稿件、规则、检查器或自动检查结果已改变，旧自查不能放行当前版本')
    else:
        errors.append('缺少逐项自查记录')
    for result in automatic_results:
        if result.status in {'FAIL', 'WARN'}:
            errors.append(f'自动检查仍待解决：{result.check_id} [{result.status}]')
        elif result.status not in {'PASS', 'INFO'}:
            errors.append(f'未知自动检查状态：{result.check_id}')
    if not automatic_results:
        errors.append('没有自动检查记录')
    checked_rows = {}
    counts = {}
    for key in ('items', 'manual_review'):
        rows = record.get(key, [])
        if not isinstance(rows, list):
            errors.append(f'{key}不是逐项记录列表')
            rows = []
        by_id = {}
        expected_ids = {r['id'] for r in template[key]}
        for row in rows:
            if not isinstance(row, dict) or not isinstance(row.get('id'), str):
                errors.append(f'{key}包含无效条目')
                continue
            item_id = row['id']
            if item_id in by_id:
                errors.append(f'{key}条目重复：{item_id}')
            if item_id not in expected_ids:
                errors.append(f'{key}包含未知条目：{item_id}')
            by_id[item_id] = row
        evaluated = []
        for required in template[key]:
            row = by_id.get(required['id'])
            reasons = ['缺少本条自查'] if row is None else _validate_row(
                row, required, record_dir, human_required=(key == 'manual_review'))
            errors.extend(f"{required['id']}：{reason}" for reason in reasons)
            evaluated.append({'id': required['id'], 'requirement': required['requirement'],
                              'status': 'FAIL' if reasons else 'PASS', 'response': row,
                              'problems': reasons})
        checked_rows[key] = evaluated
        counts[key] = {'required': len(evaluated), 'passed': sum(r['status'] == 'PASS' for r in evaluated)}
    if diagnostic_only:
        errors.append('本次为仅检查模式，不具备交付放行效力')
    return {'status': 'FAIL' if errors else 'PASS', 'allow_delivery': not errors,
            'counts': counts, 'blocking_reasons': errors, 'rows': checked_rows,
            'context': context, 'diagnostic_only': diagnostic_only,
            'notice': '逐项记录可核对不等于机器证明全部事实；人工和页面检查须实际完成。'}, template


def markdown_rows(gate):
    def cell(value):
        return str(value or '').replace('|', '\\|').replace('\n', ' ')
    lines = ['## 逐项自查与交付放行', '', f"交付结论：{gate['status']}；允许交付：{gate['allow_delivery']}。", '',
             '任何未通过项都必须修正并重新核查。生成了文件不等于完成交付。', '']
    for key, title in [('items', '67项原始清单'), ('manual_review', '必要人工与页面复核')]:
        lines += [f'### {title}', '', '| 打钩 | 编号与要求 | 自查结果 | 最终复核 | 范围与依据 | 未通过原因 |',
                  '|---|---|---|---|---|---|']
        for item in gate['rows'][key]:
            row = item['response'] or {}
            evidence = row.get('evidence') if isinstance(row.get('evidence'), list) else []
            description = '; '.join(f"{e.get('path', '')} / {e.get('location', '')} / {e.get('observation', '')}" for e in evidence if isinstance(e, dict))
            values = ['[x]' if item['status'] == 'PASS' else '[ ]', item['id']+' '+item['requirement'],
                      row.get('result'), row.get('final_result'), str(row.get('scope') or '')+' '+description,
                      '; '.join(item['problems'])]
            lines.append('| '+' | '.join(cell(v) for v in values)+' |')
        lines.append('')
    lines += ['### 阻断原因', ''] + ['- '+reason for reason in gate['blocking_reasons']]
    return lines
