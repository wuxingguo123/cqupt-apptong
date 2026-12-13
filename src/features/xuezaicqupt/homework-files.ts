// #ifdef APP-PLUS
import { create, invoke, type HomeworkFile, type JavaObject } from './standard-android'
// #endif

type ActivityResult = (request: number, result: number, intent: JavaObject) => void
const filePickerRequest = 4736

export async function chooseHomeworkFile(): Promise<HomeworkFile | undefined> {
  // #ifdef APP-PLUS
  const activity = plus.android.runtimeMainActivity() as JavaObject & { onActivityResult?: ActivityResult }
  const document = create('android.content.Intent', 'android.intent.action.OPEN_DOCUMENT')
  invoke(document, 'addCategory', 'android.intent.category.OPENABLE')
  invoke(document, 'setType', '*/*')

  return new Promise((resolve, reject) => {
    const previous = activity.onActivityResult
    activity.onActivityResult = (request, result, intent) => {
      if (request !== filePickerRequest) {
        if (typeof previous === 'function') previous.call(activity, request, result, intent)
        return
      }
      activity.onActivityResult = previous
      if (result !== -1 || !intent) {
        resolve(undefined)
        return
      }
      try {
        const uri = invoke(intent, 'getData')
        if (!uri) throw new Error('系统没有返回所选文件。')
        resolve(copyFile(activity, uri))
      } catch (error) {
        reject(error)
      }
    }
    try {
      invoke(activity, 'startActivityForResult', document, filePickerRequest)
    } catch (error) {
      activity.onActivityResult = previous
      reject(error)
    }
  })
  // #endif
  throw new Error('请在 Android App 中选择作业附件。')
}

// #ifdef APP-PLUS
function copyFile(activity: JavaObject, uri: JavaObject): HomeworkFile {
  const resolver = invoke(activity, 'getContentResolver')
  const cursor = invoke(resolver, 'query', uri, null, null, null, null)
  let name = ''
  try {
    if (cursor && invoke(cursor, 'moveToFirst')) {
      const column = Number(invoke(cursor, 'getColumnIndex', '_display_name'))
      if (column >= 0) name = String(invoke(cursor, 'getString', column) ?? '')
    }
  } finally {
    if (cursor) invoke(cursor, 'close')
  }
  name = name.replace(/[\\/\u0000-\u001f\u007f]/g, '_').trim()
  if (!name) throw new Error('无法读取附件的文件名。')
  const mimeType = invoke(resolver, 'getType', uri) || 'application/octet-stream'
  const cache = invoke(activity, 'getCacheDir')
  const file = invoke('java.io.File', 'createTempFile', 'cqupt-homework-', '.upload', cache)
  if (!file) throw new Error('无法准备附件，请检查手机存储空间。')

  let input: JavaObject | undefined
  let output: JavaObject | undefined
  let size = 0
  let copied = false
  try {
    input = invoke(resolver, 'openInputStream', uri)
    if (!input) throw new Error('无法读取所选附件。')
    const source = invoke('java.nio.channels.Channels', 'newChannel', input)
    output = create('java.io.FileOutputStream', file)
    const target = invoke(output, 'getChannel')
    for (;;) {
      const bytes = Number(invoke(target, 'transferFrom', source, size, 8 * 1024 * 1024))
      if (!Number.isFinite(bytes) || bytes < 0) throw new Error('无法读取所选附件。')
      if (bytes === 0) break
      size += bytes
    }
    if (!size) throw new Error('所选附件是空文件。')
    copied = true
    return { file, name, mimeType, size }
  } finally {
    if (output) invoke(output, 'close')
    if (input) invoke(input, 'close')
    if (!copied) invoke(file, 'delete')
  }
}
// #endif

export function releaseHomeworkFile(file: HomeworkFile) {
  // #ifdef APP-PLUS
  invoke(file.file, 'delete')
  // #endif
}
