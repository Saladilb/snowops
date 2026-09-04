document.addEventListener('DOMContentLoaded', () => {
  const button = document.getElementById('snowops-print-report')
  if (button) button.addEventListener('click', () => window.print())
})
