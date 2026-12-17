import api from "./axios";

// 로그인 이용자 자신의 클론 이용 권한을 철회한다.
export function deleteAvailableClone(ownerEmail) {
    return api.delete("/api/viewer/clones", { params: { ownerEmail } });
}

// 초대를 수락해 현재 이용할 수 있는 클론 목록을 조회한다.
// 서버가 구현 전 API로 빈 응답을 주면 빈 목록 대신 오류로 처리한다.
export function getAvailableClones() {
  return api.get("/api/viewer/clones").then((response) => {
    if (!Array.isArray(response.data?.items)) {
      const error = new Error(
        "서버가 클론 목록을 지원하지 않아요. 백엔드를 최신 코드로 다시 실행해 주세요.",
      );
      error.emptyResponse = true;
      throw error;
    }
    return response;
  });
}

// 접근 이력 응답에 목록이 없으면(구현 전 서버) 오류로 처리한다.
function requireHistoryItems(response) {
  if (!Array.isArray(response.data?.items)) {
    const error = new Error(
      "서버가 접근 이력을 지원하지 않아요. 백엔드를 최신 코드로 다시 실행해 주세요.",
    );
    error.emptyResponse = true;
    throw error;
  }
  return response;
}

// 내 클론에 대한 정보이용자의 접근·이용 이력을 최신순으로 조회한다. viewerEmail을 주면 그 정보이용자 것만 온다.
// hideRoutine이면 허용된 대화 시작·근거 조회를 빼고 질문·음성 이용과 거부 기록만 온다. FR-078
export function getAccessHistory(page = 0, size = 20, viewerEmail, hideRoutine = false) {
  return api
    .get("/api/access/history", {
      params: {
        page,
        size,
        ...(viewerEmail ? { viewerEmail } : {}),
        ...(hideRoutine ? { hideRoutine: true } : {}),
      },
    })
    .then(requireHistoryItems);
}

// 정보이용자마다 가장 최근 접근 한 건과 전체 접근 횟수(accessCount)를 최근 접근순으로 조회한다. FR-078
export function getAccessViewers(page = 0, size = 20) {
  return api
    .get("/api/access/history/viewers", { params: { page, size } })
    .then(requireHistoryItems);
}

// 클론 목록 오류를 화면 문장으로 바꾼다.
export function cloneErrorMessage(error) {
  if (error.emptyResponse) return error.message;
  const status = error.response?.status;
  if (status === 401) return "로그인이 만료되었어요. 다시 로그인해 주세요.";
  if (error.response?.data?.message && status !== 500) return error.response.data.message;
  if (!error.response) return "서버에 연결하지 못했어요.";
  return "클론 목록을 불러오지 못했어요. 잠시 후 다시 시도해 주세요.";
}

// 클론과 대화하는 화면 주소. 소유자 이메일로 대화 상대를 지정한다.
export function cloneChatPath(ownerEmail) {
  return `/viewer/chat?owner=${encodeURIComponent(ownerEmail)}`;
}
