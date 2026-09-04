export function DriverDeviceReadiness({ issues, warnings }: {
  issues: string[]
  warnings: string[]
}) {
  if (!issues.length && !warnings.length) return null
  return <div className={issues.length ? 'driver-preflight alert alert-error' : 'driver-preflight alert alert-warning'} role="alert">
    <b>{issues.length ? 'Устройство не готово к выезду' : 'Проверьте устройство'}</b>
    {issues.map(item => <p key={`issue:${item}`}>{item}</p>)}
    {warnings.map(item => <p key={`warning:${item}`}>{item}</p>)}
  </div>
}
