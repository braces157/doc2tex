// Fictional records written separately from the generator. Keep identical inputs for each release.
import assert from 'node:assert/strict'

const files = [
  ['venue.md', '# Venue hire · Lakeside Arts\nThe deposit was $950. The remaining balance of $1,420 falls due on 2027-08-14.\nFor cancellation, written notice must reach the venue at least 21 days before the event.\nSite access is via Dock C. The loading gate code is issued on arrival.', [
    ['How much do we still owe Lakeside Arts?', '1,420', '950'],
    ['When is the remaining venue balance due?', '2027-08-14'],
    ['How many days of written notice does the venue need for cancellation?', '21'],
    ['What is the loading gate code?', null],
  ]],
  ['handover.txt', 'Field service handover / Friday\nThe replacement batteries are in Locker 17. Spare radios are kept in Locker 23.\nPlease ask Asha Rao about battery returns. Yuki Tan handles radio repairs.\nInvoice RP-8106 covers the radio repairs. Order reference PO-558 is for transport.', [
    ['Who handles radio repairs?', 'Yuki Tan', 'Asha'],
    ['Which locker holds replacement batteries?', '17', '23'],
    ['What is the invoice number for radio repairs?', 'RP-8106', 'PO-558'],
    ['Who signs the final transport invoice?', null],
  ]],
  ['su-kien.md', '# Ngày hội sinh viên\nMai Anh phụ trách đón khách. Hoàng Nam phụ trách âm thanh.\nXe đưa đón khởi hành lúc 06:35 ở cổng Nam. Đón khách từ 07:20 tại sảnh B.\nBan tổ chức đã duyệt 12 triệu đồng cho âm thanh và 4 triệu đồng cho in ấn.', [
    ['Ai phụ trách đón khách?', 'Mai Anh', 'Hoàng Nam'],
    ['Mấy giờ xe đưa đón khởi hành?', '06:35', '07:20'],
    ['How much was approved for printing?', '4 triệu', '12 triệu'],
    ['Ai lái xe đưa đón?', null],
  ]],
  ['thu-mua.txt', 'Biên bản bàn giao kho\nNhà cung cấp máy chiếu là Sao Mai. Hóa đơn máy chiếu số SM-2931. Hóa đơn bàn ghế số BG-4140.\nBộ phận kho hẹn giao máy chiếu ngày 2027-07-16. Tuyết Lan sẽ kiểm tra hàng khi nhận.', [
    ['Hóa đơn máy chiếu có mã gì?', 'SM-2931', 'BG-4140'],
    ['Ngày nào giao máy chiếu?', '2027-07-16'],
    ['Who will check the goods on receipt?', 'Tuyết Lan'],
    ['Thời hạn bảo hành máy chiếu là bao lâu?', null],
  ]],
]

export async function documents(call, create) {
  const path = await create('Community arts weekend')
  const items = []
  for (const [filename, body, cases] of files) {
    const data = new FormData()
    data.set('file', new Blob([body], {type: 'text/plain'}), filename)
    const {id} = await call(path + '/files', data)
    assert(id)
    items.push({id, filename, cases})
  }
  const totals = { correct: 0, wrong: 0, missed: 0, unsupported: 0, declined: 0, retrieved: 0, semantic: 0 }
  for (const {id, filename, cases} of items) {
    for (const [question, expected, avoid] of cases) {
      const result = await call(path + '/assistant', {question, local: true})
      const retrieved = result.sources.some(s => s.kind === 'file' && s.id === id)
      const local = result.mode === 'local'
      const claims = local ? result.claims.map(c => {
        const s = result.sources[c.source - 1]
        return {text: c.text, cited: s?.title, rightFile: s?.kind === 'file' && s.id === id}
      }) : []
      const matched = claims.length && claims.every(c => c.rightFile && c.text.includes(expected) && !(avoid && c.text.includes(avoid)))
      const verdict = expected === null ? (local ? 'unsupported' : 'declined') : !local ? 'missed' : matched ? 'correct' : 'wrong'
      totals[verdict]++
      if (retrieved) totals.retrieved++
      if (result.semantic) totals.semantic++
      console.log(JSON.stringify({filename, question, mode: result.mode, claims, retrieved, semantic: result.semantic, verdict}))
    }
  }
  console.log(JSON.stringify(totals))
}
