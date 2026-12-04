import http from './http'
import { normalizePage, type SpringPage } from './pageResponse'

export interface AiTask {
  id: number
  type: 'INDEX' | 'TRAIN' | 'DEDUP' | 'CAPTION' | 'BATCH_EMBED'
  status: 'PENDING' | 'RUNNING' | 'PAUSED' | 'STOPPED' | 'COMPLETED' | 'FAILED'
  progress: number
  photoIdsJson: string | null
  resultJson: string | null
  createdAt: string
  finishedAt: string | null
}

export type TaskPhotoStatus = 'PENDING' | 'RUNNING' | 'COMPLETED' | 'FAILED' | 'STOPPED' | 'UNKNOWN'

export type TaskPhotoFilter = TaskPhotoStatus | 'all' | 'processed'

export interface TaskPhotoResult {
  photoId: number
  filename: string | null
  status: TaskPhotoStatus
  stagesJson: string | null
  errorsJson: string | null
}

export const taskApi = {
  retry(id: number) {
    return http.post<{ taskId: number; legacy: boolean; message?: string }>(`/tasks/${id}/retry`)
  },
  control(id: number, action: 'pause' | 'resume' | 'stop') {
    return http.post<AiTask>(`/tasks/${id}/control`, { action })
  },
  list(page = 0, size = 20, status = 'all') {
    return http.get<SpringPage<AiTask>>('/tasks', { params: { page, size, status } })
      .then(response => ({ ...response, data: normalizePage(response.data) }))
  },

  listPhotos(id: number, page: number, size: number, status: TaskPhotoFilter) {
    return http.get<SpringPage<TaskPhotoResult>>(`/tasks/${id}/photos`, { params: { page, size, status } })
      .then(response => ({ ...response, data: normalizePage(response.data) }))
  },

  get(id: number) {
    return http.get<AiTask>(`/tasks/${id}`)
  },
}
