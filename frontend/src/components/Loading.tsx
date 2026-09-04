export function Loading({ label = 'Загружаем данные' }: { label?: string }) {
  return <div className="loading"><span /><p>{label}</p></div>
}

