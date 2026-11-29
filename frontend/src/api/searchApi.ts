import http from './http'
import type { Photo } from '@/types'
import { normalizePage, type SpringPage } from './pageResponse'

export interface SearchParams {
  query?: string
  type?: 'text' | 'semantic'
  minSimilarity?: number
  startDate?: string
  endDate?: string
  personId?: number
  tagId?: number
  minRating?: number
  maxRating?: number
  hasDescription?: boolean
  inTimeline?: boolean
  folderId?: number
  fileType?: string
  sortBy?: string
  sortOrder?: string
  page?: number
  size?: number
}

export const searchApi = {
  search(params: SearchParams) {
    return http.get<SpringPage<Photo>>('/search', { params })
      .then(response => ({ ...response, data: normalizePage(response.data) }))
  },
}
