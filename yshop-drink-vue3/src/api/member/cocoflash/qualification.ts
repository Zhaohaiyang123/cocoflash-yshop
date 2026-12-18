import request from '@/config/axios'
const root = '/member/cocoflash/qualification'
export const page = (pageNo: number) => request.get({ url: `${root}/page`, params: { pageNo, pageSize: 20 } })
export const detail = (id: string) => request.get({ url: `${root}/detail`, params: { id } })
export const archives = () => request.get({ url: `${root}/archives` })
export const review = (data: any) => request.put({ url: `${root}/review`, data })
export const suspend = (data: any) => request.put({ url: `${root}/suspend`, data })
export async function proof(id: string) {
  const { ticket } = await request.post<{ ticket: string }>({ url: `${root}/proof/${encodeURIComponent(id)}/ticket` })
  return request.download<Blob>({ url: `${root}/proof/view`, params: { ticket } })
}
