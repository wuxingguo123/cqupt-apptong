const notificationPermission = 'android.permission.POST_NOTIFICATIONS'
const channelId = 'yuketang-activity'
let noticeId = 0
let androidSpeech: PlusAndroidInstanceObject | undefined
let speechReady = false
let pendingSpeech = ''
let iosSpeech: PlusIosInstanceObject | undefined

function androidSdk() {
  return Number(plus.android.getAttribute('android.os.Build$VERSION', 'SDK_INT'))
}

export function requestNotificationPermission() {
  if (typeof plus === 'undefined' || plus.os.name !== 'Android') return
  const openSettingsHint = () => uni.showToast({ title: '可在系统设置中开启通知', icon: 'none' })
  try {
    if (androidSdk() < 33 || uni.getAppAuthorizeSetting().notificationAuthorized === 'authorized') return
    plus.android.requestPermissions([notificationPermission], result => {
      if (!result.granted?.includes(notificationPermission)) openSettingsHint()
    }, openSettingsHint)
  } catch {
    openSettingsHint()
  }
}

export function showNotification(content: string) {
  if (typeof plus === 'undefined' || plus.os.name !== 'Android') {
    uni.showToast({ title: content, icon: 'none', duration: 3000 })
    return
  }
  try {
    const android = plus.android
    const invoke = android.invoke.bind(android) as (target: object | string, method: string, ...args: unknown[]) => any
    const create = android.newObject.bind(android) as (name: string, ...args: unknown[]) => PlusAndroidInstanceObject
    const activity = android.runtimeMainActivity()
    const manager = invoke(activity, 'getSystemService', 'notification')
    const sdk = androidSdk()
    if (sdk >= 24 && !invoke(manager, 'areNotificationsEnabled')) return
    if (sdk >= 26) {
      const channel = create('android.app.NotificationChannel', channelId, '雨课堂提醒', 4)
      invoke(manager, 'createNotificationChannel', channel)
    }
    const builder = sdk >= 26
      ? create('android.app.Notification$Builder', activity, channelId)
      : create('android.app.Notification$Builder', activity)
    const icon = Number(android.getAttribute('android.R$drawable', 'ic_dialog_info'))
    invoke(builder, 'setSmallIcon', icon)
    invoke(builder, 'setContentTitle', '雨课堂助手')
    invoke(builder, 'setContentText', content)
    invoke(builder, 'setAutoCancel', true)
    const packageManager = invoke(activity, 'getPackageManager')
    const intent = invoke(packageManager, 'getLaunchIntentForPackage', invoke(activity, 'getPackageName'))
    if (intent) {
      const pending = invoke('android.app.PendingIntent', 'getActivity', activity, 0, intent, 0x0c000000)
      invoke(builder, 'setContentIntent', pending)
    }
    invoke(manager, 'notify', ++noticeId, invoke(builder, 'build'))
  } catch {
    uni.showToast({ title: content, icon: 'none', duration: 3000 })
  }
}

export function speak(content: string) {
  if (typeof plus === 'undefined') return
  try {
    if (plus.os.name === 'Android') {
      const android = plus.android
      const invoke = android.invoke.bind(android) as (target: object | string, method: string, ...args: unknown[]) => any
      const playback = (text: string) => {
        if (androidSpeech) invoke(androidSpeech, 'speak', text, 1, null, String(Date.now()))
      }
      if (speechReady) return playback(content)
      pendingSpeech = content
      if (androidSpeech) return
      const listener = android.implements('android.speech.tts.TextToSpeech$OnInitListener', {
        onInit: (status: number) => {
          if (!androidSpeech) return
          if (status !== 0) {
            invoke(androidSpeech, 'shutdown')
            androidSpeech = undefined
            return
          }
          speechReady = true
          invoke(androidSpeech, 'setLanguage', android.newObject('java.util.Locale', 'zh-CN'))
          if (pendingSpeech) playback(pendingSpeech)
          pendingSpeech = ''
        },
      })
      const create = android.newObject.bind(android) as (name: string, ...args: unknown[]) => PlusAndroidInstanceObject
      androidSpeech = create('android.speech.tts.TextToSpeech', android.runtimeMainActivity(), listener)
    } else if (plus.os.name === 'iOS') {
      const ios = plus.ios
      iosSpeech ??= ios.newObject('AVSpeechSynthesizer')
      const utterance = ios.invoke('AVSpeechUtterance', 'speechUtteranceWithString:', content)
      const voice = ios.invoke('AVSpeechSynthesisVoice', 'voiceWithLanguage:', 'zh-CN')
      ios.invoke(utterance, 'setVoice:', voice)
      ios.invoke(iosSpeech, 'speakUtterance:', utterance)
    }
  } catch {
    // An unavailable speech engine should not interrupt classroom monitoring.
  }
}
