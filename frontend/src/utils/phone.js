export const formatPhone = (value) => {
  const international = value.startsWith("+");
  const digits = value.replace(/\D/g, "").slice(0, 15);
  if (international) return `+${digits}`;
  if (!digits.startsWith("0")) return digits;
  const areaLength = digits.startsWith("02") ? 2 : 3;
  if (digits.length <= areaLength) return digits;
  const rest = digits.slice(areaLength);
  if (rest.length <= 4) return `${digits.slice(0, areaLength)}-${rest}`;
  const middleLength = rest.length > 7 ? 4 : 3;
  return `${digits.slice(0, areaLength)}-${rest.slice(0, middleLength)}-${rest.slice(middleLength)}`;
};

export const formatPhoneInput = (event, previous) => {
  const input = event.currentTarget;
  let raw = input.value;
  let cursor = input.selectionStart ?? raw.length;
  const inputType = event.nativeEvent.inputType;
  if (inputType?.startsWith("delete") && raw.replace(/\D/g, "") === previous.replace(/\D/g, "")) {
    const removeAt = inputType === "deleteContentBackward" ? cursor - 1 : cursor;
    if (removeAt >= 0 && /\d/.test(raw[removeAt] ?? "")) {
      raw = raw.slice(0, removeAt) + raw.slice(removeAt + 1);
      if (inputType === "deleteContentBackward") cursor--;
    }
  }
  const digitsBeforeCursor = raw.slice(0, cursor).replace(/\D/g, "").length;
  const formatted = formatPhone(raw);
  input.value = formatted;
  let nextCursor = formatted.startsWith("+") && cursor > 0 ? 1 : 0;
  let seen = 0;
  while (nextCursor < formatted.length && seen < digitsBeforeCursor) {
    if (/\d/.test(formatted[nextCursor])) seen++;
    nextCursor++;
  }
  input.setSelectionRange(nextCursor, nextCursor);
  return formatted;
};
