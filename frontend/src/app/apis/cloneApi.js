import api from "./axios";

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
