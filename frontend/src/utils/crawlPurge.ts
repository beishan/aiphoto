import type { CrawlJob } from '@/types'

export function selectTaskPage(selected: number[], page: CrawlJob[], checked: boolean) {
  const ids = new Set(selected)
  for (const job of page) {
    if (checked) ids.add(job.id)
    else ids.delete(job.id)
  }
  return [...ids]
}

export function planTaskPurge(page: CrawlJob[], selected: number[]) {
  const ids = new Set(selected)
  return page.filter(job => ids.has(job.id))
    .map(job => job.id)
}

export async function purgeTasks(
  ids: number[],
  purge: (id: number) => Promise<{ data: { success: number; fileFail: number } }>,
  progress: (completed: number) => void,
) {
  const deleted = new Set<number>()
  // Limit staging storage cleanup to one job at a time.
  for (const [index, id] of ids.entries()) {
    try {
      const { data } = await purge(id)
      if (data.success === 1 && data.fileFail === 0) deleted.add(id)
    } catch {
      // A job may have started since confirmation. Keep it selected for review.
    }
    progress(index + 1)
  }
  return deleted
}
