import json
import unittest
from evaluation import evaluate
from providers import payload


class EvaluationTest(unittest.TestCase):
    def test_valid_and_fenced(self):
        report = json.dumps({'summary': 'Failure', 'hypotheses': [{'description': 'Check logs', 'evidenceIds': ['E1']}],
                             'recommendations': ['Inspect logs'], 'limitations': ['No logs']})
        self.assertTrue(evaluate(report, ['E1'])['accepted'])
        self.assertFalse(evaluate(report, ['E2'])['accepted'])
        self.assertFalse(evaluate('```json\n' + report + '\n```', ['E1'])['native_json'])
        self.assertFalse(evaluate(report + '{}', ['E1'])['accepted'])
        self.assertFalse(evaluate('{}', ['E1'])['accepted'])

    def test_rejects_prose_references_and_bounds(self):
        valid = {'summary': 'E1 healthy', 'hypotheses': [], 'recommendations': [], 'limitations': []}
        self.assertTrue(evaluate(json.dumps(valid), ['E1'])['accepted'])
        for key in ('summary', 'recommendations', 'limitations'):
            value = 'Investigate E777' if key == 'summary' else ['Inspect e999']
            result = evaluate(json.dumps({**valid, key: value}), ['E1'])
            self.assertFalse(result['accepted'])
            self.assertEqual('UNKNOWN_EVIDENCE_REFERENCE', result['validation_error'])
        report = {**valid, 'hypotheses': [{'description': 'Find E777', 'evidenceIds': ['E1']}]}
        self.assertFalse(evaluate(json.dumps(report), ['E1'])['accepted'])
        self.assertFalse(evaluate(json.dumps({**valid, 'recommendations': ['x'] * 4}), ['E1'])['accepted'])
        duplicate = json.dumps(valid).replace('"summary":', '"summary":"duplicate","summary":')
        self.assertFalse(evaluate(duplicate, ['E1'])['accepted'])

    def test_provider_payloads(self):
        self.assertEqual('json_object', payload('cloudflare', 'x', [], {})['response_format']['type'])
        result = payload('openrouter', 'x', [], {})
        self.assertEqual('deny', result['provider']['data_collection'])
        self.assertEqual(0, result['provider']['max_price']['prompt'])
        self.assertTrue(result['provider']['require_parameters'])
