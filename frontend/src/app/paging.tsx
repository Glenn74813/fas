import { TableCell, TablePagination, TableSortLabel } from '@mui/material'
import { useState } from 'react'

/** One page of a long list from the server (MP 17-03). */
export interface Page<T> { items: T[]; total: number; page: number; size: number; sort: string; direction: 'asc' | 'desc' }

export interface Paging { page: number; size: number; sort: string; direction: 'asc' | 'desc' }

/** The page, size and sort of a list; changing the sort or the filter goes back to the first page. */
export function usePaging(defaultSort: string, size = 50) {
  const [paging, setPaging] = useState<Paging>({ page: 0, size, sort: defaultSort, direction: 'desc' })
  const sortBy = (sort: string) => setPaging(nextSort(paging, sort))
  return { paging, setPaging, sortBy, reset: () => setPaging({ ...paging, page: 0 }) }
}

/** Clicking a column: the same one again flips the direction; another one sorts by it, ascending, from the first page. */
export function nextSort(p: Paging, sort: string): Paging {
  return { ...p, page: 0, sort, direction: p.sort === sort ? (p.direction === 'asc' ? 'desc' : 'asc') : 'asc' }
}

/** The query string of a page request, added to the list's own filter. */
export function pageQuery(p: Paging): string {
  return `page=${p.page}&size=${p.size}&sort=${encodeURIComponent(p.sort)}&direction=${p.direction}`
}

/** A column header that sorts the list by its key. */
export function SortCell({ label, sortKey, paging, onSort, align }: { label: string; sortKey: string; paging: Paging; onSort: (key: string) => void; align?: 'right' }) {
  const active = paging.sort === sortKey
  return (
    <TableCell align={align} sortDirection={active ? paging.direction : false}>
      <TableSortLabel active={active} direction={active ? paging.direction : 'asc'} onClick={() => onSort(sortKey)}>{label}</TableSortLabel>
    </TableCell>
  )
}

/** Page navigation under a list: rows per page and previous/next, with the total. */
export function Pager({ page, paging, onChange }: { page: Page<unknown> | undefined; paging: Paging; onChange: (p: Paging) => void }) {
  return (
    <TablePagination component="div" count={page?.total ?? 0} page={paging.page} rowsPerPage={paging.size} rowsPerPageOptions={[25, 50, 100, 200]}
      onPageChange={(_, p) => onChange({ ...paging, page: p })} onRowsPerPageChange={(e) => onChange({ ...paging, page: 0, size: Number(e.target.value) })}
      labelRowsPerPage="Rows per page" />
  )
}
