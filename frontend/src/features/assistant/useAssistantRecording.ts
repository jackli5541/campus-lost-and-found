import { onBeforeUnmount, ref, shallowRef } from 'vue'

export function useAssistantRecording() {
  const recording = ref(false)
  const seconds = ref(0)
  const audio = shallowRef<Blob>()
  const audioUrl = ref('')
  const error = ref('')
  const asking = ref(false)
  let recorder: MediaRecorder | undefined
  let timer: number | undefined
  let version = 0
  let meter: AudioContext | undefined

  function releaseMeter() {
    const context = meter
    meter = undefined
    if (context && context.state !== 'closed') void context.close().catch(() => undefined)
  }

  function clearAudio() {
    audio.value = undefined
    if (audioUrl.value) URL.revokeObjectURL(audioUrl.value)
    audioUrl.value = ''
  }

  function stop() {
    window.clearInterval(timer)
    releaseMeter()
    if (recorder?.state === 'recording') recorder.stop()
    recording.value = false
  }

  function cancel() {
    version++
    asking.value = false
    stop()
    recorder?.stream.getTracks().forEach(track => track.stop())
    recorder = undefined
    clearAudio()
    error.value = ''
  }

  async function start() {
    if (recording.value || asking.value) return
    if (!navigator.mediaDevices?.getUserMedia || !window.MediaRecorder) {
      error.value = '当前环境无法录音，可以继续打字'
      return
    }
    clearAudio()
    error.value = ''
    const run = ++version
    asking.value = true
    let stream: MediaStream | undefined
    try {
      stream = await navigator.mediaDevices.getUserMedia({ audio: true })
      if (run !== version) {
        stream.getTracks().forEach(track => track.stop())
        return
      }
      const current = new MediaRecorder(stream)
      recorder = current
      const chunks: Blob[] = []
      let sampleCount = 0
      let audible = false
      let sample = () => {}
      if (window.AudioContext) {
        try {
          meter = new AudioContext()
          const context = meter
          const analyser = context.createAnalyser()
          context.createMediaStreamSource(stream).connect(analyser)
          const data = new Float32Array(analyser.fftSize)
          void context.resume().catch(() => undefined)
          sample = () => {
            if (context.state !== 'running') return
            analyser.getFloatTimeDomainData(data)
            sampleCount++
            audible ||= data.some(value => Math.abs(value) > 0.006)
          }
        } catch {
          releaseMeter()
        }
      }
      current.ondataavailable = event => chunks.push(event.data)
      current.onerror = () => {
        if (run !== version) return
        cancel()
        error.value = '录音中断，请重录或打字'
      }
      current.onstop = () => {
        current.stream.getTracks().forEach(track => track.stop())
        if (run !== version) return
        const clip = new Blob(chunks, { type: current.mimeType })
        if (!audible && sampleCount >= 4) {
          error.value = '这段录音没有检测到声音，请重录或打字'
          return
        }
        if (!clip.size || clip.size > 10 * 1024 * 1024) {
          error.value = '录音为空或超过 10 MB，请重录或打字'
          return
        }
        audio.value = clip
        audioUrl.value = URL.createObjectURL(clip)
      }
      current.start()
      recording.value = true
      seconds.value = 0
      const started = performance.now()
      timer = window.setInterval(() => {
        sample()
        seconds.value = Math.min(60, Math.floor((performance.now() - started) / 1000))
        if (seconds.value === 60) stop()
      }, 250)
    } catch {
      stream?.getTracks().forEach(track => track.stop())
      releaseMeter()
      if (run === version) error.value = '无法访问麦克风，请检查权限或继续打字'
    } finally {
      if (run === version) asking.value = false
    }
  }

  onBeforeUnmount(cancel)
  return { audio, audioUrl, error, recording, seconds, asking, start, stop, cancel, clearAudio }
}
