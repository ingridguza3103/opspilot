"""Synthetic benchmark only; fixed endpoints, explicit free models, no redirects."""
import json
import os
import re
import urllib.request

CF_MODELS = ('@cf/openai/gpt-oss-20b', '@cf/openai/gpt-oss-120b')


class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        return None


def config(provider, model):
    if provider == 'cloudflare':
        account = os.environ.get('CLOUDFLARE_ACCOUNT_ID', '')
        if not re.fullmatch('[a-fA-F0-9]{32}', account) or model not in CF_MODELS:
            raise ValueError('Invalid Cloudflare account ID or model')
        return (f'https://api.cloudflare.com/client/v4/accounts/{account}/ai/v1/chat/completions',
                os.environ['CLOUDFLARE_API_TOKEN'])
    if provider == 'openrouter' and re.fullmatch(r'[\w.-]+/[\w.-]+:free', model, re.ASCII):
        return 'https://openrouter.ai/api/v1/chat/completions', os.environ['OPENROUTER_API_KEY']
    raise ValueError('Explicit supported free model required')


def payload(provider, model, messages, schema):
    result = {'model': model, 'messages': messages, 'max_tokens': 2048}
    if provider == 'cloudflare':
        result['response_format'] = {'type': 'json_object'}
    else:
        result['response_format'] = {'type': 'json_schema', 'json_schema': {
            'name': 'diagnostic_analysis', 'strict': True, 'schema': schema}}
        result['provider'] = {'require_parameters': True, 'data_collection': 'deny', 'allow_fallbacks': False,
                              'max_price': {'prompt': 0, 'completion': 0}}
    return result


def request(provider, model, messages, schema):
    url, token = config(provider, model)
    if not token:
        raise ValueError('Missing API credential')
    req = urllib.request.Request(url, data=json.dumps(payload(provider, model, messages, schema)).encode(),
                                 headers={'Authorization': 'Bearer ' + token, 'Content-Type': 'application/json'})
    with urllib.request.build_opener(NoRedirect()).open(req, timeout=45) as response:
        body = response.read(262145)
    if len(body) > 262144:
        raise ValueError('Oversized response')
    return json.loads(body)
