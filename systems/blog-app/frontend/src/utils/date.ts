export function localDateTime(iso: string) {
  return new Date(iso).toLocaleString()
}

export function time(iso: string) {
  return new Date(iso).toLocaleString('sv-SE', { hour12: false }).slice(0, 16)
}
