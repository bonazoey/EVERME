// 작은 순서로 줄 세운 뒤 가운데 값. 짝수 개면 가운데 두 값의 평균.
export function median(values) {
  if (!values.length) return NaN;
  const s = [...values].sort((a, b) => a - b);
  const mid = Math.floor(s.length / 2);
  return s.length % 2 === 1 ? s[mid] : (s[mid - 1] + s[mid]) / 2;
}

// 줄 세운 뒤 p% 지점의 값(nearest-rank). 10개의 p90은 9번째 값.
export function percentile(values, p) {
  if (!values.length) return NaN;
  const s = [...values].sort((a, b) => a - b);
  return s[Math.max(0, Math.ceil((p / 100) * s.length) - 1)];
}
