"""Synthetic controls only: these are not real manuscript or human approvals."""
import copy
import json
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path
from types import SimpleNamespace

ROOT = Path(__file__).resolve().parents[1]
SCRIPTS = ROOT / 'skills' / 'bio-thesis-formatter' / 'scripts'
sys.path.insert(0, str(SCRIPTS))
import checklist_gate as gate
from audit_thesis_docx import _manual_review


class ChecklistGateTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.work = Path(self.temp.name)
        self.proof = self.work / 'synthetic-evidence.md'
        self.proof.write_text('Synthetic evidence only; not a real manuscript review.', encoding='utf-8')
        self.catalog = gate.load_catalog()
        self.manual = _manual_review('final')
        self.context = {'synthetic_context': True, 'document_version': 'A'}
        self.automatic = [SimpleNamespace(check_id='synthetic-auto', status='PASS')]
        self.record = gate.make_template(self.context, self.catalog, self.manual)
        for row in self.record['items'] + self.record['manual_review']:
            row.update(checked=True, result='符合要求', final_result='符合要求', scope='合成材料第1页全部内容',
                       reviewer='合成测试角色，不是真人签核', reviewer_type='human',
                       reviewed_at='2026-12-04T09:00:00+08:00', evidence=[{
                           'path': self.proof.name, 'location': '合成材料第1行',
                           'observation': '用于验证放行逻辑的合成凭据，非论文检查结果',
                           'sha256': gate.file_hash(self.proof)}])

    def evaluate(self, record=None, automatic=None, diagnostic=False):
        file = self.work / 'review.json'
        file.write_text(json.dumps(self.record if record is None else record, ensure_ascii=False), encoding='utf-8')
        result, _ = gate.evaluate(file, self.context, self.catalog, self.manual,
                                  self.automatic if automatic is None else automatic, diagnostic_only=diagnostic)
        return result

    def reject(self, record):
        result = self.evaluate(record)
        self.assertEqual(result['status'], 'FAIL')
        self.assertFalse(result['allow_delivery'])

    def test_complete_synthetic_control(self):
        result = self.evaluate()
        self.assertTrue(result['allow_delivery'])
        self.assertEqual(result['counts']['items'], {'required': 67, 'passed': 67})
        self.assertEqual(result['counts']['manual_review'], {'required': 5, 'passed': 5})

    def test_each_of_67_missing_items_blocks(self):
        for index in range(67):
            with self.subTest(id=self.record['items'][index]['id']):
                record = copy.deepcopy(self.record)
                del record['items'][index]
                self.reject(record)

    def test_empty_template_and_absent_record_block(self):
        empty = gate.make_template(self.context, self.catalog, self.manual)
        self.assertTrue(all(r['checked'] is False and not r['result'] for r in empty['items']))
        self.reject(empty)
        result, _ = gate.evaluate(None, self.context, self.catalog, self.manual, self.automatic)
        self.assertFalse(result['allow_delivery'])

    def test_duplicate_unknown_and_rewritten_requirement_block(self):
        for mutation in ('duplicate', 'unknown', 'requirement'):
            record = copy.deepcopy(self.record)
            if mutation == 'duplicate':
                record['items'].append(copy.deepcopy(record['items'][0]))
            elif mutation == 'unknown':
                record['items'][0]['id'] = 'invented'
            else:
                record['items'][0]['requirement'] = '替换成较宽松要求'
            self.reject(record)

    def test_unchecked_pending_and_unexplained_rows_block(self):
        for field, value in [('checked', False), ('checked', 'true'), ('result', ''),
                             ('result', '待确认'), ('final_result', '已按要求修改'), ('scope', '已检查')]:
            with self.subTest(field=field, value=value):
                record = copy.deepcopy(self.record)
                record['items'][0][field] = value
                self.reject(record)

    def test_none_needs_reason_and_matching_conclusion(self):
        self.record['items'][0].update(result='无', final_result='无')
        self.reject(self.record)
        self.record['items'][0]['absence_reason'] = '已检查全部合成材料，未出现该项所列对象'
        self.assertTrue(self.evaluate()['allow_delivery'])
        self.record['items'][0]['final_result'] = '符合要求'
        self.reject(self.record)

    def test_modified_needs_description_and_recheck(self):
        self.record['items'][0]['result'] = '已按要求修改'
        self.reject(self.record)
        self.record['items'][0]['modification'] = '合成材料中替换错误项并再次核对'
        self.reject(self.record)
        self.record['items'][0]['rechecked'] = True
        self.assertTrue(self.evaluate()['allow_delivery'])

    def test_missing_changed_or_unlocated_evidence_blocks(self):
        for mutation in ('missing', 'hash', 'location', 'observation', 'empty'):
            record = copy.deepcopy(self.record)
            if mutation == 'empty':
                record['items'][0]['evidence'] = []
            else:
                key, value = {'missing': ('path', 'missing.txt'), 'hash': ('sha256', '0'*64),
                              'location': ('location', ''), 'observation': ('observation', 'TODO')}[mutation]
                record['items'][0]['evidence'][0][key] = value
            self.reject(record)
        self.proof.write_text('changed after review', encoding='utf-8')
        self.reject(self.record)

    def test_stale_context_and_forged_overall_pass_block(self):
        record = copy.deepcopy(self.record)
        record['context']['document_version'] = 'old'
        record.update(status='PASS', allow_delivery=True)
        self.reject(record)

    def test_machine_labeled_review_does_not_satisfy_manual_item(self):
        self.record['manual_review'][0]['reviewer_type'] = 'machine'
        self.reject(self.record)

    def test_missing_manual_reviewer_or_time_blocks(self):
        for mutation in ('manual', 'reviewer', 'reviewed_at'):
            record = copy.deepcopy(self.record)
            if mutation == 'manual':
                record['manual_review'].pop()
            else:
                record['items'][0][mutation] = ''
            self.reject(record)

    def test_automatic_fail_warn_unknown_and_empty_block(self):
        for status in ('FAIL', 'WARN', 'unexpected'):
            result = self.evaluate(automatic=[SimpleNamespace(check_id='synthetic-auto', status=status)])
            self.assertFalse(result['allow_delivery'])
        self.assertFalse(self.evaluate(automatic=[])['allow_delivery'])

    def test_check_only_never_authorizes_delivery(self):
        self.assertFalse(self.evaluate(diagnostic=True)['allow_delivery'])

    def test_duplicate_json_keys_block(self):
        file = self.work / 'duplicate.json'
        file.write_text('{"items": [], "items": []}', encoding='utf-8')
        with self.assertRaises(ValueError):
            gate.read_json(file)

    def test_cli_default_gate_and_evidence_output_protection(self):
        cli = SCRIPTS / 'bio_thesis.py'
        doc = self.work / 'synthetic.docx'
        init = subprocess.run([sys.executable, '-B', '-X', 'utf8', str(cli), 'init', '--output', str(doc),
                               '--review-stage', 'blind'], stdin=subprocess.DEVNULL, timeout=30,
                              capture_output=True, text=True, encoding='utf-8')
        self.assertEqual(init.returncode, 0, init.stderr)
        output, template = self.work / 'audit.json', self.work / 'unchecked.json'
        args = [sys.executable, '-B', '-X', 'utf8', str(cli), 'audit', '--docx', str(doc), '--review-stage', 'blind',
                '--sensitive-names', 'SyntheticAuditIdentity', '--json-report', str(output),
                '--review-template', str(template)]
        result = subprocess.run(args, stdin=subprocess.DEVNULL, timeout=30, capture_output=True, text=True, encoding='utf-8')
        self.assertEqual(result.returncode, 1, result.stdout + result.stderr)
        report = json.loads(output.read_text(encoding='utf-8'))
        self.assertEqual(report['review_summary']['FAIL'], 0, report['checks'])
        self.assertFalse(report['delivery_gate']['allow_delivery'])
        self.assertEqual(len(report['delivery_gate']['rows']['items']), 67)
        self.assertEqual(len(json.loads(template.read_text(encoding='utf-8'))['manual_review']), 6)
        repeated = subprocess.run(args, stdin=subprocess.DEVNULL, timeout=30, capture_output=True, text=True, encoding='utf-8')
        self.assertEqual(repeated.returncode, 2)
        self.assertIn('Refusing to overwrite', repeated.stderr)
        review = self.work / 'review.json'
        review.write_text(json.dumps(self.record, ensure_ascii=False), encoding='utf-8')
        original = self.proof.read_bytes()
        alias = subprocess.run([sys.executable, '-B', '-X', 'utf8', str(cli), 'audit', '--docx', str(doc),
                                '--review-record', str(review), '--md-report', str(self.proof)],
                               stdin=subprocess.DEVNULL, timeout=30, capture_output=True, text=True, encoding='utf-8')
        self.assertEqual(alias.returncode, 2, alias.stdout + alias.stderr)
        self.assertEqual(self.proof.read_bytes(), original)


if __name__ == '__main__':
    unittest.main(verbosity=2)
