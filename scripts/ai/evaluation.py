"""Deterministic shape/reference checks; semantic quality requires human review."""
import json
import re

REFERENCE = re.compile(r"(?<![A-Za-z0-9_])[Ee][0-9]+(?![A-Za-z0-9_])")


def unique_fields(pairs):
    result = {}
    for key, value in pairs:
        if key in result:
            raise ValueError('Duplicate JSON field')
        result[key] = value
    return result


def reject_constant(value):
    raise ValueError('Non-JSON constant')


def evaluate(content, allowed):
    if not isinstance(content, str) or len(content) > 24000:
        return {'valid_json': False, 'accepted': False, 'validation_error': 'CONTENT_BOUNDS'}
    raw = content.strip()
    fenced = raw.startswith('```json\n') and raw.endswith('```')
    try:
        obj = json.loads(raw[8:-3].strip() if fenced else raw,
                         object_pairs_hook=unique_fields, parse_constant=reject_constant)
    except ValueError:
        return {'valid_json': False, 'accepted': False, 'validation_error': 'INVALID_JSON'}

    def text(value, limit):
        # Java uses UTF-16 code units for String.length().
        return isinstance(value, str) and bool(value.strip()) and len(value.encode('utf-16-le', errors='surrogatepass')) // 2 <= limit

    def strings(value, count, limit):
        return isinstance(value, list) and len(value) <= count and all(text(v, limit) for v in value)

    shape = (isinstance(obj, dict) and set(obj) == {'summary', 'hypotheses', 'recommendations', 'limitations'}
             and text(obj['summary'], 2000) and strings(obj['recommendations'], 3, 1200)
             and strings(obj['limitations'], 3, 1200) and isinstance(obj['hypotheses'], list)
             and len(obj['hypotheses']) <= 3 and all(isinstance(h, dict) and set(h) == {'description', 'evidenceIds'}
             and text(h['description'], 1200) and strings(h['evidenceIds'], 12, 8) and h['evidenceIds'] for h in obj['hypotheses']))
    grounded = False
    if shape:
        ids = set(allowed)
        prose = [obj['summary'], *obj['recommendations'], *obj['limitations'],
                 *(h['description'] for h in obj['hypotheses'])]
        grounded = (all(set(h['evidenceIds']) <= ids for h in obj['hypotheses'])
                    and all(match.group().upper() in ids for value in prose for match in REFERENCE.finditer(value)))
    error = None if grounded else ('INVALID_SCHEMA_OR_BOUNDS' if not shape else 'UNKNOWN_EVIDENCE_REFERENCE')
    return {'valid_json': True, 'native_json': not fenced, 'schema_valid': bool(shape),
            'references_valid': grounded, 'accepted': grounded, 'validation_error': error}
