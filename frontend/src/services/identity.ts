import { CompactEncrypt, importJWK, type JWK } from 'jose'
import { api, ApiError } from './api'
import type { Upload } from './items'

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

async function credentialEnvelope(purpose: Purpose, email: string, password: string) {
  if (!window.isSecureContext || !window.crypto?.subtle) {
    throw new ApiError(0, 'SECURE_CONTEXT_REQUIRED', '请通过 HTTPS 或本机 localhost 打开页面后重试')
  }
  const { challengeId, keyId, publicKey } = await api<Challenge>('/auth/challenges', 'POST', { purpose })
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

export const identityApi = {
  async register(email: string, password: string, nickname: string) {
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
    const envelope = await credentialEnvelope('LOGIN', email, password)
    try {
      return await api<Session>('/auth/login', 'POST', envelope)
    } catch (error) {
      if (error instanceof ApiError && error.status === 0) {
        const session = await this.me().catch(() => null)
        if (session && session.profile.email === email.trim().toLowerCase()) return session
      }
      throw error
    }
  },
  me: () => api<Session>('/me'),
  updateProfile: (fields: { nickname?: string; avatarMediaId?: string }, csrf: string) =>
    api<Profile>('/me', 'PATCH', fields, csrf),

  uploadAvatar(file: File, csrf: string) {
    const form = new FormData()
    form.set('purpose', 'AVATAR')
    form.set('file', file)
    return api<Upload>('/media', 'POST', form, csrf)
  },
  logout: (csrf: string) => api<{ loggedOut: boolean }>('/auth/logout', 'POST', undefined, csrf),
}
