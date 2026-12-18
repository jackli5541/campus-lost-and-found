import { api } from './api'
import type { Upload } from './items'

type MediaPurpose = 'AVATAR' | 'MESSAGE' | 'ITEM' | 'LOST_REPORT'

export async function prepareImage(file: File, purpose: MediaPurpose): Promise<File> {
  const maxEdge = purpose === 'AVATAR' ? 512 : 1600
  if (!['image/jpeg', 'image/png', 'image/webp'].includes(file.type) || file.size > 5 * 1024 * 1024) return file

  let image: ImageBitmap | undefined
  try {
    image = await createImageBitmap(file)
    // Preserve the server's image dimension validation.
    if (image.width * image.height > 24_000_000) return file
    const scale = Math.min(1, maxEdge / Math.max(image.width, image.height))
    if (scale === 1 && file.size <= 256 * 1024) return file

    const canvas = document.createElement('canvas')
    canvas.width = Math.max(1, Math.round(image.width * scale))
    canvas.height = Math.max(1, Math.round(image.height * scale))
    const context = canvas.getContext('2d')
    if (!context) return file
    // The server stores opaque JPEGs, including images with transparent backgrounds.
    context.fillStyle = '#fff'
    context.fillRect(0, 0, canvas.width, canvas.height)
    context.imageSmoothingQuality = 'high'
    context.drawImage(image, 0, 0, canvas.width, canvas.height)
    const blob = await new Promise<Blob | null>(resolve => canvas.toBlob(resolve, 'image/jpeg', 0.84))
    if (!blob || blob.size >= file.size) return file
    return new File([blob], 'upload.jpg', { type: 'image/jpeg' })
  } catch {
    // Unsupported browser decoders can still use the original server-side image conversion.
    return file
  } finally {
    image?.close()
  }
}

export async function uploadMedia(file: File, purpose: MediaPurpose, csrf: string): Promise<Upload> {
  const form = new FormData()
  form.set('purpose', purpose)
  form.set('file', await prepareImage(file, purpose))
  return api<Upload>('/media', 'POST', form, csrf, undefined, { timeoutMs: 90_000 })
}
