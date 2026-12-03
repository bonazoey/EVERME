import api from "./axios";

// 접근 등급 1~4를 화면 표기 L1~L4와 설명으로 바꾼다.
export const accessLevelDescriptions = [
  "취미 · 관심사",
  "가족관계 · 개인적인 경험",
  "건강 · 종교",
  "인증정보 · 매우 민감한 기록",
];

export function accessLabel(level) {
  return `L${level}`;
}

// 서버가 기대한 형식 대신 빈 응답을 주면(구현 전 API가 실행 중인 경우) 오류로 처리한다.
function requireBody(check) {
  return (response) => {
    if (!response.data || !check(response.data)) {
      const error = new Error("서버가 초대 기능을 지원하지 않아요. 백엔드를 최신 코드로 다시 실행해 주세요.");
      error.emptyResponse = true;
      throw error;
    }
    return response;
  };
}

// 소유자가 이메일·최대 접근 등급으로 정보이용자를 초대한다.
export function sendInvitation(email, maxAccessLevel, groupId) {
  return api
    .post("/api/invitation", { email, maxAccessLevel, groupId })
    .then(requireBody((data) => data.id != null));
}

// 소유자의 정보이용자 목록을 조회한다. status: active·pending·rejected·expired (삭제한 이용자는 오지 않음)
export function getMembers() {
  return api
    .get("/api/access/members", { params: { size: 100 } })
    .then(requireBody((data) => Array.isArray(data.items)));
}

// 정보이용자 한 명의 최대 접근 등급을 바꾼다. kind는 목록 행의 종류(grant: 이용 중, invitation: 수락 전 초대)다.
export function changeMemberAccess(member, maxAccessLevel) {
  return api
    .patch(
      `/api/access/members/${member.id}/access`,
      { maxAccessLevel },
      { params: { kind: member.kind } },
    )
    .then(requireBody((data) => data.id != null));
}

// 정보이용자를 삭제한다. 이용 중이면 권한을 철회하고, 수락 전 초대면 취소한다.
export function deleteMember(member) {
  return api
    .delete(`/api/access/members/${member.id}`, { params: { kind: member.kind } })
    .then(requireBody((data) => data.id != null));
}

// 화면에서 모아 둔 변경사항을 한 번에 저장한다. 서버가 한 트랜잭션으로 처리해 하나라도 실패하면 아무것도 저장하지 않는다.
// changes: { deletedGroupIds: [id], groups: [{ id | tempId, name, maxAccessLevel }],
//            members: [{ id, kind, groupId | groupTempId, maxAccessLevel }] }
export function saveAccessChanges(changes) {
  return api
    .post("/api/access/members/changes", changes)
    .then(requireBody((data) => data.createdGroupIds != null));
}

// 그룹 접근 범위를 바꾼다. 범위를 넘는 그룹원만 서버가 그룹 범위로 낮추고, 낮춘 인원(loweredCount)을 돌려준다.
export function changeGroupAccess(groupId, maxAccessLevel) {
  return api
    .patch(`/api/access/groups/${groupId}/access`, { maxAccessLevel })
    .then(requireBody((data) => data.id != null));
}

// 소유자가 만든 정보이용자 그룹 목록을 조회한다. 각 그룹의 maxAccessLevel은 그룹원 등급의 상한이다.
export function getGroups() {
  return api
    .get("/api/access/groups", { params: { size: 100 } })
    .then(requireBody((data) => Array.isArray(data.items)));
}

// 로그인 회원이 받은 초대 목록을 조회한다.
export function getReceivedInvitations() {
  return api
    .get("/api/invitation/viewer")
    .then(requireBody((data) => Array.isArray(data.items)));
}

// 받은 초대를 수락(ACCEPT)하거나 거절(REJECT)한다.
export function respondInvitation(invitationId, decision) {
  return api
    .patch(`/api/invitation/viewer/${invitationId}`, { decision })
    .then(requireBody((data) => data.id != null));
}

// 백엔드 오류를 화면 문장으로 바꾼다. 서버가 준 안내 문구를 우선한다.
export function invitationErrorMessage(error) {
  if (error.emptyResponse) return error.message;
  const status = error.response?.status;
  if (status === 401) return "로그인이 만료되었어요. 다시 로그인해 주세요.";
  if (error.response?.data?.message && status !== 500) return error.response.data.message;
  if (!error.response) return "서버에 연결하지 못했어요.";
  return "요청을 처리하지 못했어요. 잠시 후 다시 시도해 주세요.";
}
