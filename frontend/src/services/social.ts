import { api, type CursorPage } from './api'

export interface PublicPerson {
  id: string
  nickname: string
  avatarUrl: string | null
}

export interface Comment {
  id: string
  body: string
  author: PublicPerson
  createdAt: string
}

export interface OwnComment {
  id: string
  body: string
  createdAt: string
  item: {
    id: string
    name: string | null
    removed: boolean
  }
}

export interface Conversation {
  id: string
  peer: PublicPerson
  lastMessage: {
    body: string | null
    hasImage: boolean
  }
  updatedAt: string
}

export interface MessageInput {
  clientMsgId: string
  body: string | null
  imageMediaId: string | null
}

export interface Message {
  id: string
  clientMsgId: string
  sender: PublicPerson
  body: string | null
  imageUrl: string | null
  createdAt: string
}

interface MessagePage extends CursorPage<Message> {
  latestCursor: string | null
  peer: PublicPerson
}

interface UploadedImage {
  assetId: string
  previewUrl: string
  expiresAt: string
}

function withQuery(path: string, filters: Record<string, string | null | undefined>): string {
  const params = new URLSearchParams()
  for (const [name, value] of Object.entries(filters)) {
    if (value) {
      params.set(name, value)
    }
  }
  return params.size ? `${path}?${params}` : path
}

function itemCommentsPath(id: string): string {
  return `/items/${encodeURIComponent(id)}/comments`
}

function messagesPath(id: string): string {
  return `/me/conversations/${encodeURIComponent(id)}/messages`
}

export const socialApi = {
  comments(id: string, cursor?: string) {
    return api<CursorPage<Comment>>(withQuery(itemCommentsPath(id), { cursor }))
  },

  postComment(id: string, body: string, csrf: string) {
    return api<Comment>(itemCommentsPath(id), 'POST', { body }, csrf)
  },

  ownComments(q: string, cursor?: string) {
    return api<CursorPage<OwnComment>>(withQuery('/me/comments', { q, cursor }))
  },

  deleteComment(id: string, csrf: string) {
    return api<void>(`/me/comments/${encodeURIComponent(id)}`, 'DELETE', undefined, csrf)
  },

  conversations(cursor?: string) {
    return api<CursorPage<Conversation>>(withQuery('/me/conversations', { cursor }))
  },

  startConversation(peerUserId: string, csrf: string) {
    return api<{ id: string }>('/me/conversations', 'POST', { peerUserId }, csrf)
  },

  messages(id: string, filters: { cursor?: string; after?: string } = {}) {
    return api<MessagePage>(withQuery(messagesPath(id), filters))
  },

  uploadImage(file: File, csrf: string) {
    const form = new FormData()
    form.set('purpose', 'MESSAGE')
    form.set('file', file)
    return api<UploadedImage>('/media', 'POST', form, csrf)
  },

  send(id: string, input: MessageInput, csrf: string) {
    return api<Message>(messagesPath(id), 'POST', input, csrf)
  },
}
