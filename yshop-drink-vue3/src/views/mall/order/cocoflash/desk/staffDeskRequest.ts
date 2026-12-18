import request from '@/config/axios'
// Axios retains this local config field through retries; it is never an HTTP header or parameter.
export default {
  get: <T = any>(option: any) => request.get<T>({ ...option, staffDeskInline: true }),
  post: <T = any>(option: any) => request.post<T>({ ...option, staffDeskInline: true })
}
