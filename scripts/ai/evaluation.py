"""Deterministic shape checks; semantic quality requires human review."""
import json


def evaluate(content, allowed):
    if not isinstance(content, str) or len(content) > 24000:
        return {'valid_json': False, 'accepted': False}
    raw = content.strip()
    fenced = raw.startswith('```json\n') and raw.endswith('```')
    try:
        obj = json.loads(raw[8:-3].strip() if fenced else raw)
    except ValueError:
        return {'valid_json': False, 'accepted': False}

    def text(value, limit):
        return isinstance(value, str) and bool(value.strip()) and len(value) <= limit

    def strings(value, count, limit):
        return isinstance(value, list) and len(value) <= count and all(text(v, limit) for v in value)

    shape = (isinstance(obj, dict) and set(obj) == {'summary', 'hypotheses', 'recommendations', 'limitations'}
             and text(obj['summary'], 2000) and strings(obj['recommendations'], 8, 1200)
             and strings(obj['limitations'], 8, 1200) and isinstance(obj['hypotheses'], list)
             and len(obj['hypotheses']) <= 8 and all(isinstance(h, dict) and set(h) == {'description', 'evidenceIds'}
             and text(h['description'], 1200) and strings(h['evidenceIds'], 12, 8) and h['evidenceIds'] for h in obj['hypotheses']))
    grounded = bool(shape and all(set(h['evidenceIds']) <= set(allowed) for h in obj['hypotheses']))
    return {'valid_json': True, 'native_json': not fenced, 'schema_valid': bool(shape),
            'references_valid': grounded, 'accepted': grounded}
