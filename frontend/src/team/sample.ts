export async function sampleScan() {
  const page = document.createElement('canvas')
  page.width = 1440
  page.height = 1640
  const pen = page.getContext('2d')!
  pen.fillStyle = 'white'
  pen.fillRect(0, 0, page.width, page.height)
  pen.fillStyle = '#193e31'
  pen.font = 'bold 84px Arial'
  pen.fillText('INVOICE', 112, 205)
  pen.fillRect(112, 268, 1216, 5)
  pen.fillStyle = '#161616'
  pen.font = '54px Arial'
  const lines = [
    'Vendor: Northwind Supplies',
    'Invoice number: INV-2048',
    'Due date: 2027-01-15',
    'Total: USD 1,250.00',
  ]
  lines.forEach((line, index) => pen.fillText(line, 112, 425 + 128 * index))
  pen.fillRect(112, 938, 1216, 3)
  pen.font = '40px Arial'
  pen.fillText('Office supplies and stationery', 112, 1070)
  pen.fillText('Sample document for invoice review', 112, 1430)
  const png = await new Promise<Blob>((resolve, reject) =>
    page.toBlob(blob => blob ? resolve(blob) : reject(), 'image/png'))
  return new File([png], 'Northwind-INV-2048.png', { type: 'image/png' })
}
