// Each segment is generated from the saved answer and verified by the server before playback.
export async function playVerifiedAudio({ audio, load, signal, onPlaying,
  createUrl = (blob) => URL.createObjectURL(blob), revokeUrl = (url) => URL.revokeObjectURL(url) }) {
  const controller = new AbortController();
  let finish;
  let url;
  const abort = () => { controller.abort(); audio.pause(); finish?.(); };
  signal.addEventListener("abort", abort, { once: true });
  if (signal.aborted) abort();
  // Capture prefetch failures immediately, including while the preceding segment is playing.
  const fetchSegment = (index) => Promise.resolve().then(() => {
    if (controller.signal.aborted) return {};
    return load(index, controller.signal);
  }).then((value) => ({ value }), (error) => ({ error }));
  try {
    let pending = fetchSegment(0);
    for (let index = 0; !controller.signal.aborted; index++) {
      const { value, error } = await pending;
      if (controller.signal.aborted) return;
      if (error) throw error;
      const { blob, segmentCount = 1 } = value;
      const more = index + 1 < segmentCount;
      if (more) pending = fetchSegment(index + 1);
      url = createUrl(blob);
      audio.src = url;
      await new Promise((resolve, reject) => {
        finish = resolve;
        audio.onended = resolve;
        audio.onerror = () => reject(new Error("답변 음성을 재생하지 못했습니다."));
        Promise.resolve(audio.play()).then(() => {
          if (!controller.signal.aborted) onPlaying?.();
        }, reject);
      });
      finish = undefined;
      audio.onended = null;
      audio.onerror = null;
      revokeUrl(url);
      url = undefined;
      if (!more) break;
    }
  } finally {
    controller.abort();
    signal.removeEventListener("abort", abort);
    audio.pause();
    audio.onended = null;
    audio.onerror = null;
    audio.removeAttribute("src");
    if (url) revokeUrl(url);
  }
}
