export interface CursorPage<T> {
  items: T[]
  nextCursor: string | null
}

type ErrorEnvelope = {
  error: { code: string; message: string }
  requestId: string
}

export class ApiError extends Error {
  constructor(
    readonly status: number,
    readonly code: string,
    message: string,
    readonly requestId?: string,
  ) {
    super(message)
  }
}

export async function api<T>(path: string, method = 'GET', body?: object, csrf?: string,
    extraHeaders?: HeadersInit, options?: { signal?: AbortSignal; timeoutMs?: number }): Promise<T> {
  const response = await apiResponse(path, method, body, csrf, extraHeaders, options)
  if (response.status === 204) return undefined as T
  const payload = await response.json().catch(() => null)
  if (!payload || typeof payload !== 'object' || !('data' in payload)) {
    throw new ApiError(0, 'INVALID_RESPONSE', '未收到完整的服务响应，请稍后重试')
  }
  return payload.data as T
}

export async function apiResponse(path: string, method: string, body?: object, csrf?: string,
    extraHeaders?: HeadersInit, options?: { signal?: AbortSignal; timeoutMs?: number }): Promise<Response> {
  const headers = new Headers(extraHeaders)
  if (!headers.has('Accept')) headers.set('Accept', 'application/json')
  if (body !== undefined && !(body instanceof FormData)) headers.set('Content-Type', 'application/json')
  if (csrf) headers.set('X-CSRF-Token', csrf)

  const timeout = AbortSignal.timeout(options?.timeoutMs ?? (body instanceof FormData ? 30_000 : 12_000))
  const signal = options?.signal ? AbortSignal.any([options.signal, timeout]) : timeout
  let response: Response
  try {
    response = await fetch('/api/v1' + path, {
      method,
      headers,
      body: body instanceof FormData ? body : body === undefined ? undefined : JSON.stringify(body),
      credentials: 'same-origin',
      cache: 'no-store',
      signal,
    })
  } catch {
    if (path === '/media' && timeout.aborted) {
      throw new ApiError(0, 'CONNECTION_FAILED', '图片上传超时，请检查网络后重试')
    }
    throw new ApiError(0, 'CONNECTION_FAILED', '连接超时或服务不可用，请稍后重试')
  }
  if (!response.ok) {
    const failure = await response.json().catch(() => null) as ErrorEnvelope | null
    const retryAfter = response.headers.get('Retry-After')
    const message = response.status === 429 && retryAfter
      ? `请求过于频繁，请在 ${retryAfter} 秒后重试`
      : failure?.error?.message ?? '服务暂时不可用，请稍后重试'
    throw new ApiError(response.status, failure?.error?.code ?? 'REQUEST_FAILED', message, failure?.requestId)
  }
  return response
}

export function errorMessage(error: unknown): string {
  return error instanceof ApiError ? error.message : '操作未完成，请稍后重试'
}
