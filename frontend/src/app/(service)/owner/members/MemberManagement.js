"use client";

import { Fragment, useCallback, useEffect, useRef, useState } from "react";
import Button from "@/components/Button";
import Badge from "@/components/Badge";
import Card from "@/components/Card";
import SectionNav from "@/components/SectionNav";
import Notice from "@/components/Notice";
import Modal from "@/components/Modal";
import Field from "@/components/Field";
import Icon from "@/components/Icon";
import {
  accessLabel,
  deleteMember,
  getGroups,
  getMembers,
  invitationErrorMessage,
  saveAccessChanges,
  sendInvitation,
} from "@/app/apis/invitationApi";
// 서버 상태값을 화면 표기로 바꾼다. 삭제(철회)한 이용자는 서버 목록에 오지 않는다.
const memberStatusLabels = {
  active: "정상",
  pending: "초대 중",
  rejected: "초대 거절",
  expired: "초대 만료",
};
// 이용 중이 아니어서 접근 범위를 바꾸거나 그룹을 옮길 수 없는 상태
const inactiveStatuses = ["초대 거절", "초대 만료"];
// 화면에서 그룹을 가리키는 키. 저장된 그룹은 g{id}, 저장 전 새 그룹은 new-{번호}다.
const savedGroupKey = (id) => `g${id}`;
// 이용자 행 식별자. 권한(grant)과 초대(invitation)의 id가 겹칠 수 있어 종류와 함께 쓴다.
const memberKey = (member) => `${member.kind}:${member.id}`;
// 정보이용자·그룹 목록을 함께 불러와 화면에서 쓰는 형태(그룹은 키로 연결)로 바꾼다.
async function fetchMembers() {
  const [memberResponse, groupResponse] = await Promise.all([
    getMembers(),
    getGroups(),
  ]);
  // 그룹 level은 그룹 접근 범위(그룹원 개인 등급의 상한)다.
  const groups = groupResponse.data.items.map((group) => ({
    key: savedGroupKey(group.id),
    id: group.id,
    name: group.name,
    level: group.maxAccessLevel ?? 1,
  }));
  const groupKeys = new Set(groups.map((group) => group.key));
  const members = memberResponse.data.items.map((item) => {
    const key = item.groupId == null ? null : savedGroupKey(item.groupId);
    return {
      id: item.id,
      kind: item.kind,
      name: item.name || item.email.split("@")[0],
      email: item.email,
      groupKey: groupKeys.has(key) ? key : null,
      status: memberStatusLabels[item.status] ?? item.status,
      level: item.maxAccessLevel,
    };
  });
  return { members, groups };
}
// 마지막으로 불러온 서버 상태(saved)와 화면 상태를 비교해 저장할 변경사항을 만든다.
// 거절·만료된 초대는 바꿀 수 없으므로 보내지 않는다(그룹 삭제 시 미분류 처리는 서버가 한다).
function collectChanges(saved, groups, members) {
  const currentKeys = new Set(groups.map((group) => group.key));
  const deletedGroupIds = saved.groups
    .filter((group) => !currentKeys.has(group.key))
    .map((group) => group.id);
  const savedGroups = new Map(saved.groups.map((group) => [group.key, group]));
  const groupChanges = [];
  for (const group of groups) {
    const before = savedGroups.get(group.key);
    if (!before) {
      groupChanges.push({
        tempId: group.key,
        name: group.name,
        maxAccessLevel: group.level,
      });
    } else if (before.name !== group.name || before.level !== group.level) {
      groupChanges.push({
        id: group.id,
        name: before.name !== group.name ? group.name : null,
        maxAccessLevel: before.level !== group.level ? group.level : null,
      });
    }
  }
  const savedMembers = new Map(
    saved.members.map((member) => [memberKey(member), member]),
  );
  const memberChanges = [];
  for (const member of members) {
    const before = savedMembers.get(memberKey(member));
    if (
      !before ||
      inactiveStatuses.includes(member.status) ||
      (before.groupKey === member.groupKey && before.level === member.level)
    )
      continue;
    const target = groups.find((group) => group.key === member.groupKey);
    memberChanges.push({
      id: member.id,
      kind: member.kind,
      groupId: target?.id ?? null,
      groupTempId: target && target.id == null ? target.key : null,
      maxAccessLevel: member.level,
    });
  }
  return {
    deletedGroupIds,
    groups: groupChanges,
    members: memberChanges,
    count: deletedGroupIds.length + groupChanges.length + memberChanges.length,
  };
}
const accessLevels = [
  "취미 · 관심사",
  "가족관계 · 개인적인 경험",
  "건강 · 종교",
  "인증정보 · 매우 민감한 기록",
];
// 슬라이더 채움 색. 저장하지 않은 변경(changed)은 녹색과 명도·채도가 같은 주황 계열로 표시한다.
const sliderFills = {
  saved: ["bg-green/30", "bg-green/50", "bg-green/75", "bg-green"],
  changed: ["bg-changed/30", "bg-changed/50", "bg-changed/75", "bg-changed"],
};
const sliderThumbs = {
  saved: "[&::-webkit-slider-thumb]:bg-green [&::-moz-range-thumb]:bg-green",
  changed:
    "[&::-webkit-slider-thumb]:bg-changed [&::-moz-range-thumb]:bg-changed",
};
function AccessSlider({
  value,
  label,
  disabled,
  onChange,
  changed = false,
  fullWidth = false,
}) {
  const tone = changed ? "changed" : "saved";
  return (
    <div className={`${fullWidth ? "w-full" : "w-60"} py-1`}>
      <div className="text-[12px] font-medium text-green">
        {`L${value} · ${accessLevels[value - 1]}`}
        {changed && <span className="sr-only"> (저장하지 않은 변경)</span>}
      </div>
      <div className={`relative h-4 ${disabled ? "opacity-40" : ""}`}>
        <div
          aria-hidden="true"
          className="pointer-events-none absolute inset-x-1.5 top-1/2 h-1.5 -translate-y-1/2 rounded-full bg-green-light"
        >
          <span
            className={`absolute inset-y-0 left-0 rounded-full ${sliderFills[tone][value - 1]}`}
            style={{ width: `${((value - 1) / 3) * 100}%` }}
          />
          <span className="absolute left-1/3 top-1/2 h-1 w-px -translate-x-1/2 -translate-y-1/2 bg-ink/40" />
          <span className="absolute left-2/3 top-1/2 h-1 w-px -translate-x-1/2 -translate-y-1/2 bg-ink/40" />
        </div>
        <input
          type="range"
          min="1"
          max="4"
          step="1"
          value={value}
          disabled={disabled}
          aria-label={`${label} 접근 범위`}
          aria-valuetext={`L${value} ${accessLevels[value - 1]}`}
          onChange={(event) => onChange(Number(event.target.value))}
          className={`relative z-10 m-0 block h-4 w-full cursor-pointer appearance-none bg-transparent focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-green disabled:cursor-not-allowed [&::-webkit-slider-runnable-track]:h-1.5 [&::-webkit-slider-runnable-track]:bg-transparent [&::-webkit-slider-thumb]:-mt-0.75 [&::-webkit-slider-thumb]:size-3 [&::-webkit-slider-thumb]:appearance-none [&::-webkit-slider-thumb]:rounded-full [&::-moz-range-track]:h-1.5 [&::-moz-range-track]:bg-transparent [&::-moz-range-thumb]:size-3 [&::-moz-range-thumb]:rounded-full [&::-moz-range-thumb]:border-0 ${sliderThumbs[tone]}`}
        />
      </div>
    </div>
  );
}
// 정보이용자 관리: 초대, 그룹 만들기·이름 변경·삭제·이동, 개인·그룹 등급을 화면에 모았다가 저장 버튼으로 한 번에 저장한다.
// 페이지(page.js)의 main 안에 바로 놓이도록 감싸는 요소 없이 렌더링한다.
export default function MemberManagement() {
  // 화면에 보이는(저장 전 변경이 반영된) 이용자·그룹
  const [members, setMembers] = useState([]);
  const [groups, setGroups] = useState([]);
  // 마지막으로 불러온 서버 상태. 화면 상태와 비교해 저장할 변경사항을 만든다.
  const [saved, setSaved] = useState({ members: [], groups: [] });
  const [loading, setLoading] = useState(true);
  const [loadError, setLoadError] = useState("");
  const [inviteLevel, setInviteLevel] = useState(1);
  const [inviteEmail, setInviteEmail] = useState("");
  const [inviteError, setInviteError] = useState("");
  const [inviting, setInviting] = useState(false);
  const [inviteNotice, setInviteNotice] = useState(null);
  const [modal, setModal] = useState(null);
  const [expandedGroups, setExpandedGroups] = useState([]);
  const [selectedGroup, setSelectedGroup] = useState(null);
  const [saving, setSaving] = useState(false);
  const changes = collectChanges(saved, groups, members);
  // 저장된 등급과 다른 슬라이더를 주황 계열로 표시하기 위한 저장 상태(새 그룹은 저장된 값이 없어 변경으로 본다)
  const savedMemberLevels = new Map(
    saved.members.map((member) => [memberKey(member), member.level]),
  );
  const savedGroupLevels = new Map(
    saved.groups.map((group) => [group.key, group.level]),
  );
  // 그룹 범위를 넘는 개인 등급을 막았을 때 그 그룹 바로 아래에 보여 줄 경고 { key: 그룹 키, text }
  const [groupWarning, setGroupWarning] = useState(null);
  // 페이지를 나가려는 링크·버튼. 저장하지 않은 변경이 있으면 확인 창을 띄우고, 나가기를 고르면 다시 누른다.
  const [leaveTarget, setLeaveTarget] = useState(null);
  const leaving = useRef(false);
  async function submitInvite(event) {
    event.preventDefault();
    const email = inviteEmail.trim();
    if (!email) {
      setInviteError("초대할 이메일을 입력해 주세요.");
      return;
    }
    setInviting(true);
    setInviteError("");
    try {
      const { data } = await sendInvitation(email, inviteLevel);
      // 보낸 초대가 목록에 '초대 중'으로 보이도록 서버 목록을 다시 불러온다.
      reloadMembers();
      setInviteNotice(
        data.inviteeRegistered === false
          ? {
              tone: "warning",
              text: `${data.inviteeEmail}은(는) 아직 가입하지 않은 이메일이에요. 이 주소로 가입하면 7일 안에 ${data.accessLabel} 초대를 수락할 수 있어요. 주소에 오타가 없는지 확인해 주세요.`,
            }
          : {
              tone: "success",
              text: `${data.inviteeEmail}님에게 ${data.accessLabel} 초대를 보냈어요. 7일 안에 수락할 수 있어요.`,
            },
      );
      setInviteEmail("");
      setInviteLevel(1);
      setModal(null);
    } catch (error) {
      setInviteError(invitationErrorMessage(error));
    } finally {
      setInviting(false);
    }
  }
  // 그룹 슬라이더를 움직이는 동안 구성원의 원래 등급(그룹 키 → 이용자 키 → 등급).
  // 범위를 낮췄다가 다시 올리면 원래 등급까지만 돌아간다. 저장하면 지운다.
  const groupBaselines = useRef(new Map());
  // 저장 전 새 그룹 키 번호
  const newGroupCount = useRef(0);
  // 서버 상태를 화면 상태로 그대로 쓴다(처음 불러올 때와 저장한 뒤).
  function applyLoaded(loaded) {
    setSaved(loaded);
    setMembers(loaded.members);
    setGroups(loaded.groups);
    groupBaselines.current.clear();
  }
  useEffect(() => {
    let cancelled = false;
    fetchMembers()
      .then((loaded) => {
        if (cancelled) return;
        applyLoaded(loaded);
        setExpandedGroups(loaded.groups.map((group) => group.key));
      })
      .catch((error) => {
        if (!cancelled) setLoadError(invitationErrorMessage(error));
      })
      .finally(() => {
        if (!cancelled) setLoading(false);
      });
    return () => {
      cancelled = true;
    };
  }, []);
  // 저장하지 않은 변경이 있으면 새로고침·창 닫기 전에 브라우저가 확인을 묻는다(문구는 브라우저가 정한다).
  const hasChanges = changes.count > 0;
  useEffect(() => {
    if (!hasChanges) return;
    const warn = (event) => {
      event.preventDefault();
      event.returnValue = "";
    };
    window.addEventListener("beforeunload", warn);
    return () => window.removeEventListener("beforeunload", warn);
  }, [hasChanges]);
  // 앱 안에서 다른 화면으로 가는 클릭(링크, 사이드바의 새 대화·로그아웃)을 먼저 받아 확인 창을 띄운다.
  // 새 탭으로 여는 클릭과 이 화면 안의 버튼은 막지 않는다.
  useEffect(() => {
    if (!hasChanges) return;
    function guard(event) {
      if (leaving.current || event.defaultPrevented || event.button !== 0) return;
      if (event.metaKey || event.ctrlKey || event.shiftKey || event.altKey) return;
      const target = event.target instanceof Element ? event.target : null;
      const link = target?.closest("a[href]");
      const button = target?.closest("button");
      let leavesPage = false;
      if (link && link.target !== "_blank") {
        const url = new URL(link.href, window.location.href);
        leavesPage =
          url.origin === window.location.origin &&
          url.pathname !== window.location.pathname;
      } else if (button) {
        leavesPage =
          button.getAttribute("aria-label") === "새 대화 생성" ||
          button.textContent.trim() === "로그아웃";
      }
      if (!leavesPage) return;
      event.preventDefault();
      event.stopImmediatePropagation();
      setLeaveTarget(link ?? button);
    }
    window.addEventListener("click", guard, true);
    return () => window.removeEventListener("click", guard, true);
  }, [hasChanges]);
  // 나가기를 고르면 막아 두었던 링크·버튼을 다시 눌러 원래 이동을 그대로 실행한다.
  function leavePage() {
    const target = leaveTarget;
    setLeaveTarget(null);
    leaving.current = true;
    target?.click();
    leaving.current = false;
  }
  // 초대를 보낸 뒤처럼 이용자 목록이 바뀌었을 때 다시 불러온다.
  // 화면에서 바꾸고 아직 저장하지 않은 이용자의 그룹·등급과 그룹 변경은 그대로 둔다.
  function reloadMembers() {
    const savedBefore = new Map(
      saved.members.map((member) => [memberKey(member), member]),
    );
    const staged = new Map(
      members.map((member) => [memberKey(member), member]),
    );
    fetchMembers()
      .then((loaded) => {
        setSaved((current) => ({ ...current, members: loaded.members }));
        setMembers(
          loaded.members.map((member) => {
            const before = savedBefore.get(memberKey(member));
            const now = staged.get(memberKey(member));
            const edited =
              before &&
              now &&
              (before.groupKey !== now.groupKey || before.level !== now.level);
            return edited
              ? { ...member, groupKey: now.groupKey, level: now.level }
              : member;
          }),
        );
        setLoadError("");
      })
      .catch((error) => setLoadError(invitationErrorMessage(error)));
  }
  // 모아 둔 변경사항을 한 번에 저장한다. 서버가 한 트랜잭션으로 처리해 실패하면 아무것도 저장되지 않고 화면의 변경은 남는다.
  async function saveChanges() {
    if (saving || !hasChanges) return;
    setSaving(true);
    try {
      const { data } = await saveAccessChanges({
        deletedGroupIds: changes.deletedGroupIds,
        groups: changes.groups,
        members: changes.members,
      });
      // 저장한 새 그룹의 펼침 상태를 서버 그룹 키로 옮긴다.
      setExpandedGroups((current) =>
        current.map((key) =>
          data.createdGroupIds[key] != null
            ? savedGroupKey(data.createdGroupIds[key])
            : key,
        ),
      );
      setInviteNotice({
        tone: "success",
        text: `변경사항 ${changes.count}건을 저장했어요.`,
      });
      setGroupWarning(null);
      try {
        applyLoaded(await fetchMembers());
        setLoadError("");
      } catch (error) {
        setLoadError(invitationErrorMessage(error));
      }
    } catch (error) {
      setInviteNotice({
        tone: "warning",
        text: `${invitationErrorMessage(error)} 아무것도 저장되지 않았어요. 화면의 변경은 그대로 남아 있어요.`,
      });
    } finally {
      setSaving(false);
    }
  }
  function groupOf(key) {
    return groups.find((group) => group.key === key);
  }
  // 개인 등급 슬라이더는 화면에만 반영한다. 그룹원은 그룹 접근 범위보다 높게 설정할 수 없어
  // 범위까지만 올리고, 그 그룹 바로 아래에 경고를 보여 준다.
  function changePersonLevel(person, level) {
    const group = groupOf(person.groupKey);
    if (group && level > group.level) {
      setGroupWarning({
        key: group.key,
        text: `${group.name} 그룹의 접근 범위(${accessLabel(group.level)})보다 높게 설정할 수 없어요. 그룹 범위를 먼저 올려 주세요.`,
      });
      level = group.level;
      if (person.level === level) return;
    }
    // 그룹 슬라이더를 움직인 적이 있으면 이 구성원의 기준 등급도 새 값으로 바꾼다.
    groupBaselines.current.get(person.groupKey)?.set(memberKey(person), level);
    setMembers((current) =>
      current.map((member) =>
        memberKey(member) === memberKey(person) ? { ...member, level } : member,
      ),
    );
  }
  // 그룹 슬라이더는 그룹 접근 범위(그룹원 등급의 상한)를 화면에서 바꾼다. 범위를 넘는 구성원만 범위로 낮추고 나머지는 그대로 둔다.
  // 거절·만료된 초대는 개인 슬라이더와 같이 건너뛴다.
  function changeGroupLevel(group, groupMembers, level) {
    if (!groupBaselines.current.has(group.key)) {
      groupBaselines.current.set(
        group.key,
        new Map(
          groupMembers
            .filter((person) => !inactiveStatuses.includes(person.status))
            .map((person) => [memberKey(person), person.level]),
        ),
      );
    }
    const baseline = groupBaselines.current.get(group.key);
    // 그룹 범위를 움직이면 이 그룹의 범위 경고는 지운다.
    setGroupWarning((current) => (current?.key === group.key ? null : current));
    setGroups((current) =>
      current.map((item) => (item.key === group.key ? { ...item, level } : item)),
    );
    setMembers((current) =>
      current.map((person) =>
        baseline.has(memberKey(person))
          ? { ...person, level: Math.min(baseline.get(memberKey(person)), level) }
          : person,
      ),
    );
  }
  const [deleting, setDeleting] = useState(false);
  // 이용자 삭제는 바로 저장한다. 이용 중이면 권한을 철회하고, 수락 전 초대면 취소한다.
  // 다른 이용자·그룹의 저장하지 않은 변경은 그대로 둔다.
  async function removePerson(person) {
    setDeleting(true);
    try {
      await deleteMember(person);
      const key = memberKey(person);
      groupBaselines.current.get(person.groupKey)?.delete(key);
      const remaining = (list) =>
        list.filter((member) => memberKey(member) !== key);
      setMembers(remaining);
      setSaved((current) => ({
        ...current,
        members: remaining(current.members),
      }));
      setInviteNotice({
        tone: "success",
        text:
          person.kind === "invitation"
            ? person.status === "초대 거절"
              ? `${person.name}님의 거절된 초대를 목록에서 삭제했어요.`
              : `${person.name}님에게 보낸 초대를 취소했어요.`
            : `${person.name}님은 이제 내 클론을 이용할 수 없어요.`,
      });
    } catch (error) {
      setInviteNotice({ tone: "warning", text: invitationErrorMessage(error) });
      reloadMembers();
    } finally {
      setDeleting(false);
      closeModal();
    }
  }
  const [groupName, setGroupName] = useState("");
  const [selectedMemberKey, setSelectedMemberKey] = useState(null);
  // 이동할 그룹 키. 빈 문자열이면 미분류다.
  const [destination, setDestination] = useState("");
  const selectedPerson = members.find(
    (person) => memberKey(person) === selectedMemberKey,
  );
  // 옮길 그룹의 접근 범위보다 개인 등급이 높으면 옮길 수 없다(서버도 같은 규칙으로 거부).
  const destinationGroup = groupOf(destination);
  const moveBlocked = Boolean(
    selectedPerson && destinationGroup && selectedPerson.level > destinationGroup.level,
  );
  // 같은 이름(대소문자 무시)의 그룹이 이미 있는지 본다. 이름을 바꾸는 그룹 자신은 빼고 본다.
  const nameTaken = groups.some(
    (group) =>
      group.name.toLowerCase() === groupName.trim().toLowerCase() &&
      (modal === "group-create" || group.key !== selectedGroup),
  );
  // 그룹 만들기·이름 변경은 화면에만 반영하고 저장 버튼을 누를 때 저장한다. 새 그룹의 접근 범위는 L1이다.
  function saveGroup(event) {
    event.preventDefault();
    const name = groupName.trim();
    if (!name || nameTaken) return;
    if (modal === "group-create") {
      newGroupCount.current += 1;
      const key = `new-${newGroupCount.current}`;
      setGroups((current) => [...current, { key, id: null, name, level: 1 }]);
      setExpandedGroups((current) => [...current, key]);
    } else {
      setGroups((current) =>
        current.map((group) =>
          group.key === selectedGroup ? { ...group, name } : group,
        ),
      );
    }
    closeModal();
  }
  // 그룹 삭제는 화면에만 반영한다. 구성원은 미분류로 옮기고 개인 등급은 그대로 둔다.
  function removeGroup() {
    groupBaselines.current.delete(selectedGroup);
    setGroupWarning((current) => (current?.key === selectedGroup ? null : current));
    setGroups((current) =>
      current.filter((group) => group.key !== selectedGroup),
    );
    setMembers((current) =>
      current.map((person) =>
        person.groupKey === selectedGroup ? { ...person, groupKey: null } : person,
      ),
    );
    setExpandedGroups((current) =>
      current.filter((key) => key !== selectedGroup),
    );
    closeModal();
  }
  // 그룹 이동은 화면에만 반영한다. 개인 등급은 그대로다.
  function movePerson(person, targetKey) {
    const key = memberKey(person);
    groupBaselines.current.get(person.groupKey)?.delete(key);
    groupBaselines.current.get(targetKey)?.set(key, person.level);
    setMembers((current) =>
      current.map((member) =>
        memberKey(member) === key
          ? { ...member, groupKey: targetKey || null }
          : member,
      ),
    );
    if (targetKey)
      setExpandedGroups((current) =>
        current.includes(targetKey) ? current : [...current, targetKey],
      );
    closeModal();
  }
  const closeModal = useCallback(() => setModal(null), []);
  function toggleGroup(key) {
    setExpandedGroups((current) =>
      current.includes(key)
        ? current.filter((item) => item !== key)
        : [...current, key],
    );
  }
  return (
    <>
        <div className="flex justify-between items-center gap-5 [&_p]:m-0 [@media(max-width:_1100px)]:items-start [@media(max-width:_760px)]:block [@media(max-width:_760px)]:[&_>_.ui-button]:mt-4">
          <div>
            <h1>내 이야기를 나눌 사람들</h1>
            <p className="ui-muted text-muted">
              그룹별로 정보이용자와 접근 등급을 함께 관리하세요.
            </p>
          </div>
          <Button
            onClick={() => {
              setInviteError("");
              setModal("invite");
            }}
          >
            정보이용자 초대
          </Button>
        </div>
        {inviteNotice && (
          <div
            role="status"
            className={`mt-4 flex items-start justify-between gap-3 rounded-lg p-[10px_16px] text-[14px] ${
              inviteNotice.tone === "warning"
                ? "bg-[#fff6e7] text-[#946015]"
                : "bg-green-light text-green"
            }`}
          >
            <p className="m-0">{inviteNotice.text}</p>
            <button
              type="button"
              className="shrink-0 text-[18px] leading-none opacity-80 hover:opacity-100"
              onClick={() => setInviteNotice(null)}
              aria-label="안내 닫기"
            >
              ×
            </button>
          </div>
        )}
        <SectionNav
          items={[
            { id: "member-list", label: "정보이용자·그룹" },
            { id: "access-history", label: "접근 이력" },
          ]}
        />
        <Card id="member-list" className="scroll-mt-16 border-t-0! pt-2!">
          <div className="flex justify-between items-center gap-5 [&_h2]:m-0 [&_p]:m-[8px_0_20px]">
            <div>
              <h2>
                전체 {members.length}명 · 그룹 {groups.length}개
              </h2>
              <p className="ui-muted text-muted">
                그룹을 펼쳐 구성원을 확인하고 권한을 변경한 뒤 저장하세요.
              </p>
            </div>
            <div className="flex shrink-0 gap-3">
              <Button
                variant="secondary"
                onClick={() => {
                  setGroupName("");
                  setModal("group-create");
                }}
              >
                ＋ 그룹 만들기
              </Button>
              <Button
                disabled={!hasChanges || saving}
                onClick={saveChanges}
              >
                {saving ? "저장 중..." : "저장"}
              </Button>
            </div>
          </div>
          {(loading || loadError) && (
            <p
              role={loadError ? "alert" : "status"}
              className="m-[0_0_16px] text-center text-muted"
            >
              {loadError || "정보이용자를 불러오는 중이에요..."}
            </p>
          )}
          {!loading && !loadError && members.length === 0 && (
            <p className="m-[0_0_16px] text-center text-muted">
              아직 초대한 정보이용자가 없어요. 정보이용자 초대로 시작해 보세요.
            </p>
          )}
          <div className="overflow-auto">
            <table className="min-w-190 [&_td]:py-2 [&_th]:py-3">
              <thead>
                <tr>
                  {["이름", "이메일", "접근 범위", "상태"].map((title) => (
                    <th key={title}>{title}</th>
                  ))}
                  <th>
                    <span className="sr-only">이용자 메뉴</span>
                  </th>
                </tr>
              </thead>
              {[null, ...groups].map((group, index) => {
                const groupMembers = members.filter(
                  (person) => person.groupKey === (group?.key ?? null),
                );
                return (
                  <Fragment key={group?.key ?? "ungrouped"}>
                    {group && (
                      <tbody>
                        <tr className="bg-surface font-semibold">
                          <td colSpan={2}>
                            <button
                              type="button"
                              className="flex items-center gap-3"
                              onClick={() => toggleGroup(group.key)}
                              aria-expanded={expandedGroups.includes(group.key)}
                              aria-controls={`members-${index}`}
                            >
                              <span
                                className={`inline-flex transition-transform motion-reduce:transition-none ${expandedGroups.includes(group.key) ? "rotate-180" : "rotate-90"}`}
                              >
                                <Icon name="chevron-up" size={18} />
                              </span>
                              {group.name}
                              <Badge>{groupMembers.length}명</Badge>
                            </button>
                          </td>
                          <td>
                            <AccessSlider
                              label={group.name}
                              value={group.level}
                              changed={
                                savedGroupLevels.get(group.key) !== group.level
                              }
                              onChange={(level) =>
                                changeGroupLevel(group, groupMembers, level)
                              }
                            />
                          </td>
                          <td />
                          <td>
                            <button
                              type="button"
                              className="rounded px-2 py-1 hover:bg-green-light"
                              aria-label={`${group.name} 그룹 수정`}
                              onClick={() => {
                                setSelectedGroup(group.key);
                                setGroupName(group.name);
                                setModal("group-edit");
                              }}
                            >
                              ···
                            </button>
                          </td>
                        </tr>
                        {groupWarning?.key === group.key && (
                          <tr>
                            <td colSpan={5} className="bg-[#fff6e7]">
                              <p
                                role="alert"
                                className="m-0 pl-8 text-[13px] font-medium text-[#946015]"
                              >
                                {groupWarning.text}
                              </p>
                            </td>
                          </tr>
                        )}
                      </tbody>
                    )}
                    <tbody
                      id={`members-${index}`}
                      hidden={Boolean(
                        group && !expandedGroups.includes(group.key),
                      )}
                    >
                      {groupMembers.map((person) => (
                        <tr key={memberKey(person)}>
                          <td>
                            <span className={group ? "block pl-8" : "block"}>
                              {person.name}
                            </span>
                          </td>
                          <td className="text-muted">{person.email}</td>
                          <td>
                            <AccessSlider
                              label={person.name}
                              value={person.level}
                              disabled={inactiveStatuses.includes(
                                person.status,
                              )}
                              changed={
                                savedMemberLevels.has(memberKey(person)) &&
                                savedMemberLevels.get(memberKey(person)) !==
                                  person.level
                              }
                              onChange={(level) =>
                                changePersonLevel(person, level)
                              }
                            />
                          </td>
                          <td>
                            {person.status === "정상" ? (
                              <Badge>{person.status}</Badge>
                            ) : (
                              <span className="inline-flex rounded-[7px] bg-surface px-3 py-1 text-[13px] text-muted">
                                {person.status}
                              </span>
                            )}
                          </td>
                          <td>
                            <button
                              type="button"
                              className="rounded px-2 py-1 hover:bg-green-light"
                              aria-label={`${person.name} 이용자 관리`}
                              onClick={() => {
                                setSelectedMemberKey(memberKey(person));
                                setDestination(person.groupKey ?? "");
                                setModal("person");
                              }}
                            >
                              ···
                            </button>
                          </td>
                        </tr>
                      ))}
                    </tbody>
                  </Fragment>
                );
              })}
            </table>
          </div>
        </Card>
        <Notice>
          정보이용자는 부여받은 최대 접근 등급 이하의 정보만 확인할 수 있어요.
        </Notice>
      {modal === "invite" && (
        <Modal title="내 이야기를 나눌 사람 초대" onClose={closeModal}>
          <form onSubmit={submitInvite}>
          <Field
            label="초대할 이메일"
            type="email"
            name="invite-email"
            placeholder="이메일 주소를 입력해 주세요"
            value={inviteEmail}
            onChange={(event) => setInviteEmail(event.target.value)}
            error={inviteError}
            required
          />
          <div className="my-[22px] flex flex-col gap-3 text-[14px]">
            <span>최대 접근 등급</span>
            <AccessSlider
              fullWidth
              value={inviteLevel}
              label="초대할 이용자의 최대"
              onChange={setInviteLevel}
            />
          </div>
          <Notice title="접근 등급을 확인해 주세요">
            선택한 등급 이하의 정보만 이용할 수 있어요.
          </Notice>
          <div className="flex gap-3 mt-9 [&_.ui-button]:flex-1">
            <Button onClick={closeModal} variant="secondary">
              취소
            </Button>
            <Button type="submit" disabled={inviting}>
              {inviting ? "보내는 중..." : "초대 보내기"}
            </Button>
          </div>
          </form>
        </Modal>
      )}
      {["group-create", "group-edit"].includes(modal) && (
        <Modal
          title={modal === "group-create" ? "그룹 만들기" : "그룹 수정"}
          onClose={closeModal}
        >
          <form onSubmit={saveGroup}>
            <Field
              label="그룹 이름"
              value={groupName}
              onChange={(event) => setGroupName(event.target.value)}
              maxLength={80}
              required
            />
            {nameTaken && (
              <p role="alert" className="text-[13px] text-muted">
                이미 사용 중인 그룹 이름입니다.
              </p>
            )}
            {modal === "group-edit" && (
              <button
                type="button"
                className="text-red-600"
                onClick={() => setModal("group-delete")}
              >
                그룹 삭제
              </button>
            )}
            <div className="mt-6 flex gap-3 [&_.ui-button]:flex-1">
              <Button variant="secondary" onClick={closeModal}>
                취소
              </Button>
              <Button type="submit">
                {modal === "group-create" ? "생성" : "확인"}
              </Button>
            </div>
          </form>
        </Modal>
      )}
      {modal === "group-delete" && (
        <Modal title="그룹을 삭제하시겠어요?" onClose={closeModal}>
          <p className="text-muted">
            구성원은 삭제되지 않고 미분류 이용자로 이동합니다. 개인별 접근
            범위는 유지됩니다.
          </p>
          <div className="mt-6 flex gap-3 [&_.ui-button]:flex-1">
            <Button variant="secondary" onClick={closeModal}>
              취소
            </Button>
            <Button variant="danger" onClick={removeGroup}>
              그룹 삭제
            </Button>
          </div>
        </Modal>
      )}
      {modal === "person" && selectedPerson && (
        <Modal
          title={`${selectedPerson.name} 이용자 관리`}
          onClose={closeModal}
        >
          <div className="flex flex-col gap-3">
            {/* 거절·만료된 초대는 수락될 수 없어 그룹을 옮기지 않는다(서버도 거부). */}
            {!inactiveStatuses.includes(selectedPerson.status) && (
              <Button
                variant="secondary"
                onClick={() => setModal("person-move")}
              >
                그룹 이동
              </Button>
            )}
            <Button
              variant="danger"
              onClick={() => setModal("person-delete")}
            >
              이용자 삭제
            </Button>
          </div>
        </Modal>
      )}
      {modal === "person-move" && selectedPerson && (
        <Modal title={`${selectedPerson.name} 그룹 이동`} onClose={closeModal}>
          <label className="flex flex-col gap-3 text-[14px]">
            이동할 그룹
            <select
              value={destination}
              onChange={(event) => setDestination(event.target.value)}
              className="h-12 rounded-lg border border-line bg-white px-4"
            >
              <option value="">미분류</option>
              {groups.map((group) => (
                <option key={group.key} value={group.key}>
                  {group.name}
                </option>
              ))}
            </select>
          </label>
          {moveBlocked ? (
            // 이동을 막은 이유를 경고 call-out 카드로 보여 준다(그룹 범위 경고와 같은 색).
            <div
              role="alert"
              className="mt-4 flex gap-3 rounded-[10px] border border-[#f0dcb4] bg-[#fff6e7] p-[16px_18px] text-[#946015]"
            >
              <span
                aria-hidden="true"
                className="flex size-6 shrink-0 items-center justify-center rounded-full bg-[#946015] text-[13px] font-bold text-white"
              >
                !
              </span>
              <div className="min-w-0 text-[13px] leading-[1.6]">
                <strong className="block text-[14px] font-semibold">
                  이 그룹으로 옮길 수 없어요
                </strong>
                <p className="m-[4px_0_0]">
                  {destinationGroup.name} 그룹의 접근 범위(
                  {accessLabel(destinationGroup.level)})보다 개인 등급(
                  {accessLabel(selectedPerson.level)})이 높아 옮길 수 없어요.
                  개인 등급을 낮추거나 그룹 범위를 올린 뒤 옮겨 주세요.
                </p>
                <div
                  aria-hidden="true"
                  className="mt-3 flex flex-wrap items-center gap-2 text-[12px] font-medium"
                >
                  <span className="rounded-full bg-white px-2.5 py-0.5">
                    개인 등급 {accessLabel(selectedPerson.level)}
                  </span>
                  <span>&gt;</span>
                  <span className="rounded-full bg-white px-2.5 py-0.5">
                    {destinationGroup.name} 그룹 범위{" "}
                    {accessLabel(destinationGroup.level)}
                  </span>
                </div>
              </div>
            </div>
          ) : (
            <p className="text-[13px] text-muted">
              이동 후에도 개인별 접근 범위는 유지됩니다.
            </p>
          )}
          <div className="mt-6 flex gap-3 [&_.ui-button]:flex-1">
            <Button variant="secondary" onClick={closeModal}>
              취소
            </Button>
            <Button
              disabled={moveBlocked}
              onClick={() => movePerson(selectedPerson, destination)}
            >
              이동
            </Button>
          </div>
        </Modal>
      )}
      {leaveTarget && (
        <Modal
          title="저장되지 않은 데이터가 있습니다. 정말 나가시겠습니까?"
          onClose={() => setLeaveTarget(null)}
        >
          <p className="text-muted">
            나가면 저장하지 않은 변경 {changes.count}건이 사라져요.
          </p>
          <div className="mt-6 flex gap-3 [&_.ui-button]:flex-1">
            <Button variant="secondary" onClick={() => setLeaveTarget(null)}>
              머무르기
            </Button>
            <Button variant="danger" onClick={leavePage}>
              나가기
            </Button>
          </div>
        </Modal>
      )}
      {modal === "person-delete" && selectedPerson && (
        <Modal
          title={`${selectedPerson.name}님을 삭제하시겠어요?`}
          onClose={closeModal}
        >
          <p className="text-muted">
            삭제하면 더 이상 나의 AI 클론을 이용할 수 없습니다. 이용자 삭제는
            저장 버튼 없이 바로 반영돼요.
          </p>
          <div className="mt-6 flex gap-3 [&_.ui-button]:flex-1">
            <Button variant="secondary" onClick={closeModal}>
              취소
            </Button>
            <Button
              variant="danger"
              disabled={deleting}
              onClick={() => removePerson(selectedPerson)}
            >
              이용자 삭제
            </Button>
          </div>
        </Modal>
      )}
    </>
  );
}
