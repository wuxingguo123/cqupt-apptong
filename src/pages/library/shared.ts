import type { LibraryId, Region, Seat, Venue } from '@/features/library/api'

export type SeatSlot = { date: string; start_time: string; end_time: string }
export type SelectedSeat = { seat: Seat; venue: Venue; region: Region }

export function sameId(left?: LibraryId, right?: LibraryId) {
  return left != null && right != null && String(left) === String(right)
}

export function errorText(error: unknown, fallback: string) {
  return error instanceof Error && error.message ? error.message : fallback
}

export function campusClock() {
  const china = new Date(Date.now() + 8 * 60 * 60 * 1000).toISOString()
  return { date: china.slice(0, 10), time: china.slice(11, 16) }
}

export function addDays(date: string, days: number) {
  const value = new Date(`${date}T00:00:00Z`)
  value.setUTCDate(value.getUTCDate() + days)
  return value.toISOString().slice(0, 10)
}

export function timeMinutes(time: string) {
  const [hours, minutes] = time.slice(0, 5).split(':').map(Number)
  return hours * 60 + minutes
}

export function timeText(time?: string) {
  if (!time) return '—'
  return time.includes('T') || time.includes(' ') ? time.slice(11, 16) : time.slice(0, 5)
}

export function confirmAction(title: string, content: string) {
  return new Promise<boolean>(resolve => {
    uni.showModal({
      title, content, confirmText: '确认', confirmColor: '#007567',
      success: result => resolve(result.confirm),
      fail: () => resolve(false),
    })
  })
}
