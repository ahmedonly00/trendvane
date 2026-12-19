/** One page of a newest-first list (backend `Paged<T>`). */
export interface Paged<T> {
  total: number
  page: number
  size: number
  items: T[]
}
