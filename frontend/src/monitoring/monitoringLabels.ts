export const monitoringLabels: Record<string, string> = {
  CHECKING: 'Check queued or running', UP: 'Healthy', RECOVERED: 'Recovered after retry', RECOVERING: 'Recovery in progress', DOWN: 'Unhealthy', PENDING: 'Awaiting first check',
  UNSUPPORTED: 'Not on monitoring allowlist', DISABLED: 'Disabled', PAUSED: 'Scheduler disabled', STALE: 'Stale data',
}

export const failureLabels: Record<string, string> = {
  HTTP_STATUS: 'Unexpected HTTP status', TIMEOUT: 'Request timed out', TRANSPORT: 'Connection or transport error',
  UNEXPECTED_CONTENT_TYPE: 'Unexpected response content type', INVALID_JSON: 'Invalid readiness JSON', NOT_READY: 'Readiness contract not satisfied',
  BODY_TOO_LARGE: 'Readiness response exceeded size limit',
}
