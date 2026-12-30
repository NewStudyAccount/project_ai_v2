import { ApiError } from '../../api/client'

export function message(e:unknown) {
  if(e instanceof ApiError) return e.message
  return '请求未完成，请先刷新核对结果，切勿重复提交。'
}
export function conflict(e:unknown) {
  return e instanceof ApiError && [409,412,428].includes(e.status)
}
