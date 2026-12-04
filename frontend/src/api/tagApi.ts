import http from './http'
import type { Tag, Photo } from '@/types'
import { normalizePage, type SpringPage } from './pageResponse'

export interface TagLocalizationPreview {
  id: number
  originalName: string
  chineseName: string
  photoCount: number
  merge: boolean
}

export type TagTranslation = Pick<TagLocalizationPreview, 'id' | 'originalName' | 'chineseName'>
export type TagTranslationPreview = TagTranslation & { merge: boolean }

export const tagApi = {
  list(search?: string, sortBy?: string) {
    return http.get<Tag[]>('/tags', { params: { search, sortBy } })
  },

  page(page = 0, size = 20, search?: string) {
    return http.get<SpringPage<Tag>>('/tags/page', { params: { page, size, search } })
      .then(response => ({ ...response, data: normalizePage(response.data) }))
  },

  englishPage(page = 0, size = 12) {
    return http.get<SpringPage<Tag>>('/tags/translation', { params: { page, size } })
      .then(response => ({ ...response, data: normalizePage(response.data) }))
  },

  previewTranslation(id: number) {
    return http.post<TagTranslationPreview>(`/tags/translation/${id}/preview`)
  },

  applyTranslations(changes: TagTranslation[]) {
    return http.post<{ applied: number }>('/tags/translation/apply', changes)
  },

  previewLocalization() {
    return http.get<TagLocalizationPreview[]>('/tags/localization')
  },

  localize(ids: number[]) {
    return http.post<{ applied: number }>('/tags/localization', { ids })
  },

  create(data: { name: string; color?: string; description?: string }) {
    return http.post<Tag>('/tags', data)
  },

  update(id: number, data: Partial<Tag>) {
    return http.put<Tag>(`/tags/${id}`, data)
  },

  delete(id: number) {
    return http.delete(`/tags/${id}`)
  },

  merge(sourceId: number, targetId: number) {
    return http.post('/tags/merge', { sourceId, targetId })
  },

  getPhotos(id: number, page = 0, size = 20) {
    return http.get<Photo[]>(`/tags/${id}/photos`, { params: { page, size } })
  },

  getCoverPhotos(id: number, limit = 4) {
    return http.get<Photo[]>(`/tags/${id}/cover`, { params: { limit } })
  },

  addToPhoto(photoId: number, tagId: number) {
    return http.post(`/tags/photos/${photoId}`, { tagId })
  },

  addByName(photoId: number, tagName: string) {
    return http.post(`/tags/photos/${photoId}`, { tagName })
  },

  removeFromPhoto(photoId: number, tagId: number) {
    return http.delete(`/tags/photos/${photoId}/${tagId}`)
  },

  batchAdd(photoIds: number[], tagId: number) {
    return http.post('/tags/batch-add', { photoIds, tagId })
  },

  batchRemove(photoIds: number[], tagId: number) {
    return http.post('/tags/batch-remove', { photoIds, tagId })
  },
}
