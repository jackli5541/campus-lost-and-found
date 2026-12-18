import { CompactEncrypt, importJWK, type JWK } from 'jose'
import { api, ApiError } from './api'
import { uploadMedia } from './media'

export interface Profile {
  id: string
  email: string
  nickname: string
  avatarUrl: string | null
}

export interface Session {
  profile: Profile
  csrfToken: string
  expiresAt: string
}

type Purpose = 'LOGIN' | 'REGISTER'
type Challenge = { challengeId: string; keyId: string; publicKey: JWK; expiresAt: string }

// Leave a margin before the server's two-minute challenge and binding expiry.
const LOGIN_CHALLENGE_MAX_AGE = 90_000
let preparedLogin: { startedAt: number; result: Promise<Challenge | undefined> } | undefined

function requestChallenge(purpose: Purpose) {
  return api<Challenge>('/auth/challenges', 'POST', { purpose })
}

async function credentialEnvelope(purpose: Purpose, email: string, password: string, challenge?: Challenge) {
  if (!window.isSecureContext || !window.crypto?.subtle) {
    throw new ApiError(0, 'SECURE_CONTEXT_REQUIRED', '请通过 HTTPS 或本机 localhost 打开页面后重试')
  }
  const { challengeId, keyId, publicKey } = challenge ?? await requestChallenge(purpose)
  try {
    const key = await importJWK(publicKey, 'RSA-OAEP-256')
    const payload = new TextEncoder().encode(JSON.stringify({ challengeId, purpose, email, password }))
    const ciphertext = await new CompactEncrypt(payload)
      .setProtectedHeader({ alg: 'RSA-OAEP-256', enc: 'A256GCM', kid: keyId })
      .encrypt(key)
    return { challengeId, ciphertext }
  } catch {
    throw new ApiError(0, 'ENVELOPE_FAILED', '无法加密登录凭据，请通过安全连接重试')
  }
}

async function loginAttempt(email: string, password: string, challenge?: Challenge) {
  const envelope = await credentialEnvelope('LOGIN', email, password, challenge)
  try {
    return await api<Session>('/auth/login', 'POST', envelope)
  } catch (error) {
    if (error instanceof ApiError && error.status === 0) {
      const session = await identityApi.me().catch(() => null)
      if (session && session.profile.email === email.trim().toLowerCase()) return session
    }
    throw error
  }
}

export const identityApi = {
  prepareLogin() {
    if (!window.isSecureContext || !window.crypto?.subtle) return
    if (preparedLogin && performance.now() - preparedLogin.startedAt < LOGIN_CHALLENGE_MAX_AGE) return
    preparedLogin = {
      startedAt: performance.now(),
      result: requestChallenge('LOGIN').catch(() => undefined),
    }
  },
  async register(email: string, password: string, nickname: string) {
    // Avoid issuing overlapping binding cookies when switching from login to registration.
    await preparedLogin?.result
    const envelope = await credentialEnvelope('REGISTER', email, password)
    try {
      return await api<{ userId: string; next: 'LOGIN' }>('/auth/register', 'POST', { ...envelope, nickname })
    } catch (error) {
      if (error instanceof ApiError && error.status === 0) {
        throw new ApiError(0, 'REGISTRATION_UNCONFIRMED', '注册结果暂无法确认，可以先尝试使用原凭据登录')
      }
      throw error
    }
  },
  async login(email: string, password: string) {
    const prepared = preparedLogin
    preparedLogin = undefined
    const challenge = prepared && performance.now() - prepared.startedAt < LOGIN_CHALLENGE_MAX_AGE
      ? await prepared.result : undefined
    try {
      return await loginAttempt(email, password, challenge)
    } catch (error) {
      // The binding may have changed in another tab, or the server may have restarted.
      if (!challenge || !(error instanceof ApiError) || error.code !== 'CHALLENGE_UNAVAILABLE') throw error
      return loginAttempt(email, password)
    }
  },
  me: () => api<Session>('/me'),
  updateProfile: (fields: { nickname?: string; avatarMediaId?: string }, csrf: string) =>
    api<Profile>('/me', 'PATCH', fields, csrf),

  uploadAvatar(file: File, csrf: string) {
    return uploadMedia(file, 'AVATAR', csrf)
  },
  logout: (csrf: string) => api<{ loggedOut: boolean }>('/auth/logout', 'POST', undefined, csrf),
}
