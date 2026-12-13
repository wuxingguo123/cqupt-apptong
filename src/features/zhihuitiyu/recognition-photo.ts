import type { loadRunRecognition } from './appeals'

export type RecognitionRecord = Awaited<ReturnType<typeof loadRunRecognition>>[number]

export interface RecognitionPhotoRow extends RecognitionRecord {
  photo?: { path: string; width: number; height: number }
}

const margin = 22
const gap = 14
const headerHeight = 148
export const recognitionCanvasId = 'appeal-recognition-photo'

export function recognitionPhotoLayout(rows: RecognitionPhotoRow[]) {
  const photos = rows.some(row => row.photo)
  const columns = photos ? Math.min(rows.length, rows.length > 6 ? 3 : 2) : Math.max(1, Math.ceil(rows.length / 24))
  const cardWidth = photos ? 390 : 640
  const cardHeight = photos ? 280 : 124
  const drawingWidth = margin * 2 + columns * cardWidth + (columns - 1) * gap
  const drawingHeight = headerHeight + Math.ceil(rows.length / columns) * (cardHeight + gap) + margin
  const scale = Math.min(1, 2048 / drawingWidth, 4096 / drawingHeight)
  return {
    photos, columns, cardWidth, cardHeight, drawingWidth, drawingHeight, scale,
    width: Math.ceil(drawingWidth * scale), height: Math.ceil(drawingHeight * scale),
  }
}

export function drawRecognitionPhoto(
  rows: RecognitionPhotoRow[], run: { date: string; start: string; end: string; place: string; originalKm: string },
  component: Parameters<typeof uni.createCanvasContext>[1],
) {
  const layout = recognitionPhotoLayout(rows)
  const canvas = uni.createCanvasContext(recognitionCanvasId, component)
  canvas.scale(layout.scale, layout.scale)
  canvas.setFillStyle('#f1f6f2')
  canvas.fillRect(0, 0, layout.drawingWidth, layout.drawingHeight)
  canvas.setFillStyle('#183a2c')
  canvas.setFontSize(34)
  canvas.fillText('跑步识别记录', margin, 52, layout.drawingWidth - margin * 2)
  canvas.setFontSize(21)
  const when = [run.date, [run.start, run.end].filter(Boolean).join('–')].filter(Boolean).join(' ')
  canvas.fillText([when, run.place, `${run.originalKm} 公里`].filter(Boolean).join(' · '), margin, 88,
    layout.drawingWidth - margin * 2)
  canvas.fillText(`学校识别记录 · 共 ${rows.length} 条`, margin, 118, layout.drawingWidth - margin * 2)

  rows.forEach((row, index) => {
    const x = margin + index % layout.columns * (layout.cardWidth + gap)
    const y = headerHeight + Math.floor(index / layout.columns) * (layout.cardHeight + gap)
    const contentWidth = layout.cardWidth - 24
    canvas.setFillStyle('#ffffff')
    canvas.fillRect(x, y, layout.cardWidth, layout.cardHeight)
    canvas.setFillStyle('#173b2a')
    canvas.setFontSize(23)
    canvas.fillText(`${index + 1}. ${row.time || '学校未提供识别时间'}`, x + 12, y + 32, contentWidth)
    canvas.setFontSize(19)
    canvas.fillText([row.place, row.channel].filter(Boolean).join(' · '), x + 12, y + 58, contentWidth)
    canvas.fillText(row.labels.join(' · '), x + 12, y + 84, contentWidth)
    if (row.photo) {
      const scale = Math.min(contentWidth / row.photo.width, 166 / row.photo.height)
      const width = row.photo.width * scale
      const height = row.photo.height * scale
      canvas.drawImage(row.photo.path, x + (layout.cardWidth - width) / 2, y + 100 + (166 - height) / 2, width, height)
    } else {
      canvas.setFillStyle('#53685e')
      canvas.fillText(row.image ? '原图暂不可读取' : '学校未提供原图', x + 12, y + 108, contentWidth)
    }
  })

  return new Promise<string>((resolve, reject) => {
    let finished = false
    const timeout = setTimeout(() => {
      finished = true
      reject(new Error('生成照片超时，请重试。'))
    }, 20_000)
    canvas.draw(false, () => {
      if (finished) return
      uni.canvasToTempFilePath({
        canvasId: recognitionCanvasId, fileType: 'jpg', quality: 0.9,
        width: layout.width, height: layout.height, destWidth: layout.width, destHeight: layout.height,
        success: result => { clearTimeout(timeout); resolve(result.tempFilePath) },
        fail: () => { clearTimeout(timeout); reject(new Error('无法生成识别记录照片，请重试。')) },
      }, component)
    })
  })
}
