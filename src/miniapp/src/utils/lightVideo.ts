// H5 only. Load the MP4 reader and muxer only after explicit opt-in.
import { BlobSource, BufferTarget, Conversion, Input, MP4, Mp4OutputFormat, Output, QTFF } from 'mediabunny'

export async function lightVideo(file: Blob, deadline: number): Promise<Blob | null> {
  const input = new Input({ source: new BlobSource(file), formats: [MP4, QTFF] })
  try {
    const video = await input.getVideoTracks()
    const audio = await input.getAudioTracks()
    if (video.length !== 1 || audio.length > 1 || (audio[0] && await audio[0].getCodec() !== 'aac')) return null
    const track = video[0]
    if (await track.getCodec() !== 'avc' || await track.hasHighDynamicRange()) return null
    const { averageBitrate, averagePacketRate } = await track.computePacketStats()
    const pixels = await track.getDisplayWidth() * await track.getDisplayHeight()
    const bitrate = Math.floor(averageBitrate * 0.8)
    // Avoid re-encoding low-rate sources. Keep the original resolution, frame rate and AAC track.
    if (!(bitrate >= Math.max(2_000_000, pixels * averagePacketRate * 0.105))) return null
    const target = new BufferTarget()
    const conversion = await Conversion.init({
      input, output: new Output({ format: new Mp4OutputFormat(), target }),
      video: { codec: 'avc', bitrate, forceTranscode: true },
      tracks: 'all', showWarnings: false,
    })
    if (!conversion.isValid || conversion.discardedTracks.length || Date.now() >= deadline) return null
    const timer = setTimeout(() => { void conversion.cancel().catch(() => {}) }, deadline - Date.now())
    try {
      await conversion.execute()
      if (!target.buffer) return null
      return new Blob([target.buffer], { type: 'video/mp4' })
    } finally {
      clearTimeout(timer)
    }
  } finally {
    input.dispose()
  }
}
