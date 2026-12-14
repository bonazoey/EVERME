// Plays a saved answer segment by segment: the next segment is fetched while the current one plays.
// load(index, signal) returns { pcm, segmentCount, segmentEnd }; pcm is a stream of PCM chunks that
// playStream(value, signal, onStart) plays as it arrives.
// segmentCount may be a Promise when the first segment arrives before the answer is saved.
// onPlaying(index, value, progress): progress(chars) is the played fraction (0~1).
export async function playSegmentedAudio({ load, signal, onPlaying, playStream }) {
  const controller = new AbortController();
  const abort = () => controller.abort();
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
      const next = await pending;
      if (controller.signal.aborted) return;
      if (!next) break;
      const { value, error } = next;
      if (error) throw error;
      // 다음 구간은 전체 구간 수가 정해지는 대로 지금 구간 재생과 동시에 불러온다.
      pending = Promise.resolve(value.segmentCount ?? 1).then(
        (count) => (index + 1 < count ? fetchSegment(index + 1) : null), (failure) => ({ error: failure }));
      await playStream(value, controller.signal, (progress) => {
        if (!controller.signal.aborted) onPlaying?.(index, value, progress);
      });
    }
  } finally {
    controller.abort();
    signal.removeEventListener("abort", abort);
  }
}
