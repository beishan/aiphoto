import http from './http'
import type { Album, Photo } from '@/types'
import { normalizePage, type SpringPage } from './pageResponse'

export const albumApi = {
  list() {
    return http.get<Album[]>('/albums')
  },

  get(id: number) {
    return http.get<Album>(`/albums/${id}`)
  },

  getPhotos(id: number) {
    return http.get<Photo[]>(`/albums/${id}/photos`)
  },
  getPhotoPage(id: number, page = 0, size = 24) {
    return http.get<SpringPage<Photo>>(`/albums/${id}/photos/page`, { params: { page, size } })
      .then(response => ({ ...response, data: normalizePage(response.data) }))
  },

  create(data: Partial<Album>) {
    return http.post<Album>('/albums', data)
  },

  update(id: number, data: Partial<Album>) {
    return http.put<Album>(`/albums/${id}`, data)
  },

  setCoverPhoto(albumId: number, photoId: number) {
    return http.put<Album>(`/albums/${albumId}/cover`, { photoId })
  },

  addPhoto(albumId: number, photoId: number) {
    return http.post(`/albums/${albumId}/photos/${photoId}`)
  },

  batchAddPhotos(albumId: number, photoIds: number[]) {
    return http.post<{ success: number; total: number }>(`/albums/${albumId}/photos/batch`, { photoIds })
  },

  removePhoto(albumId: number, photoId: number) {
    return http.delete(`/albums/${albumId}/photos/${photoId}`)
  },

  delete(id: number) {
    return http.delete(`/albums/${id}`)
  },

  train(albumId: number, threshold?: number) {
    return http.post(`/albums/${albumId}/train`, { threshold })
  },
}
