import http from './http'
import type { PageResponse } from '@/types'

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

export const taskApi = {
  retry(id: number) {
    return http.post<{ taskId: number; legacy: boolean; message?: string }>(`/tasks/${id}/retry`)
  },
  control(id: number, action: 'pause' | 'resume' | 'stop') {
    return http.post<AiTask>(`/tasks/${id}/control`, { action })
  },
  list(page = 0, size = 20, status = 'all') {
    return http.get<PageResponse<AiTask>>('/tasks', { params: { page, size, status } })
  },

  get(id: number) {
    return http.get<AiTask>(`/tasks/${id}`)
  },
}
