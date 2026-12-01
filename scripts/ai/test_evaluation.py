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

    def test_provider_payloads(self):
        self.assertEqual('json_object', payload('cloudflare', 'x', [], {})['response_format']['type'])
        result = payload('openrouter', 'x', [], {})
        self.assertEqual('deny', result['provider']['data_collection'])
        self.assertEqual(0, result['provider']['max_price']['prompt'])
        self.assertTrue(result['provider']['require_parameters'])
