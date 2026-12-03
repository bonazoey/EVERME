"use client";

import { Fragment, useCallback, useEffect, useRef, useState } from "react";
import Button from "@/components/Button";
import Badge from "@/components/Badge";
import Card from "@/components/Card";
import Notice from "@/components/Notice";
import Modal from "@/components/Modal";
import Field from "@/components/Field";
import Icon from "@/components/Icon";
import {
  accessLabel,
  changeGroupAccess,
  changeMemberAccess,
  deleteMember,
  getGroups,
  getMembers,
  invitationErrorMessage,
  sendInvitation,
} from "@/app/apis/invitationApi";
// 서버 상태값을 화면 표기로 바꾼다. 삭제(철회)한 이용자는 서버 목록에 오지 않는다.
const memberStatusLabels = {
  active: "정상",
  pending: "초대 중",
  rejected: "초대 거절",
  expired: "초대 만료",
};
// 이용 중이 아니어서 접근 범위를 바꿀 수 없는 상태
const inactiveStatuses = ["초대 거절", "초대 만료"];
// 슬라이더를 끄는 동안 요청이 몰리지 않도록 마지막 값만 이 시간 뒤에 저장한다.
const ACCESS_SAVE_DELAY_MS = 400;
// 정보이용자·그룹 목록을 함께 불러와 화면에서 쓰는 형태(그룹은 이름으로 연결)로 바꾼다.
async function fetchMembers() {
  const [memberResponse, groupResponse] = await Promise.all([
    getMembers(),
    getGroups(),
  ]);
  // 그룹 level은 그룹 접근 범위(그룹원 개인 등급의 상한)다.
  const groups = groupResponse.data.items.map((group) => ({
    id: group.id,
    name: group.name,
    level: group.maxAccessLevel ?? 1,
  }));
  const groupNames = new Map(groups.map((group) => [group.id, group.name]));
  const members = memberResponse.data.items.map((item) => ({
    id: item.id,
    kind: item.kind,
    name: item.name || item.email.split("@")[0],
    email: item.email,
    group: groupNames.get(item.groupId) ?? null,
    status: memberStatusLabels[item.status] ?? item.status,
    level: item.maxAccessLevel,
  }));
  return { members, groups };
}
const accessLevels = [
  "취미 · 관심사",
  "가족관계 · 개인적인 경험",
  "건강 · 종교",
  "인증정보 · 매우 민감한 기록",
];
function AccessSlider({
  value,
  label,
  disabled,
  onChange,
  fullWidth = false,
}) {
  return (
    <div className={`${fullWidth ? "w-full" : "w-60"} py-1`}>
      <div className="text-[12px] font-medium text-green">
        {`L${value} · ${accessLevels[value - 1]}`}
      </div>
      <div className={`relative h-4 ${disabled ? "opacity-40" : ""}`}>
        <div
          aria-hidden="true"
          className="pointer-events-none absolute inset-x-1.5 top-1/2 h-1.5 -translate-y-1/2 rounded-full bg-green-light"
        >
          <span
            className={`absolute inset-y-0 left-0 rounded-full ${["bg-green/30", "bg-green/50", "bg-green/75", "bg-green"][value - 1]}`}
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
          className="relative z-10 m-0 block h-4 w-full cursor-pointer appearance-none bg-transparent focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-green disabled:cursor-not-allowed [&::-webkit-slider-runnable-track]:h-1.5 [&::-webkit-slider-runnable-track]:bg-transparent [&::-webkit-slider-thumb]:-mt-0.75 [&::-webkit-slider-thumb]:size-3 [&::-webkit-slider-thumb]:appearance-none [&::-webkit-slider-thumb]:rounded-full [&::-webkit-slider-thumb]:bg-green [&::-moz-range-track]:h-1.5 [&::-moz-range-track]:bg-transparent [&::-moz-range-thumb]:size-3 [&::-moz-range-thumb]:rounded-full [&::-moz-range-thumb]:border-0 [&::-moz-range-thumb]:bg-green"
        />
      </div>
    </div>
  );
}
export default function MembersPage() {
  const [members, setMembers] = useState([]);
  const [loading, setLoading] = useState(true);
  const [loadError, setLoadError] = useState("");
  const [inviteLevel, setInviteLevel] = useState(1);
  const [inviteEmail, setInviteEmail] = useState("");
  const [inviteError, setInviteError] = useState("");
  const [inviting, setInviting] = useState(false);
  const [inviteNotice, setInviteNotice] = useState(null);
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
  const [groups, setGroups] = useState([]);
  const [modal, setModal] = useState(null);
  const [expandedGroups, setExpandedGroups] = useState([]);
  const [selectedGroup, setSelectedGroup] = useState("");
  // 불러온 목록을 화면 상태에 반영한다. 그룹은 처음에 모두 펼친다.
  function applyMembers(loaded) {
    setMembers(loaded.members);
    setGroups(loaded.groups);
    setExpandedGroups(loaded.groups.map((group) => group.name));
  }
  useEffect(() => {
    let cancelled = false;
    fetchMembers()
      .then((loaded) => {
        if (cancelled) return;
        setMembers(loaded.members);
        setGroups(loaded.groups);
        setExpandedGroups(loaded.groups.map((group) => group.name));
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
  // 초대를 보낸 뒤처럼 목록이 바뀌었을 때 다시 불러온다. 실패하면 기존 목록을 유지하고 안내만 보여준다.
  function reloadMembers() {
    fetchMembers()
      .then((loaded) => {
        applyMembers(loaded);
        setLoadError("");
      })
      .catch((error) => setLoadError(invitationErrorMessage(error)));
  }
  // 이용자별 등급 저장 대기 타이머
  const accessTimers = useRef(new Map());
  useEffect(() => {
    const timers = accessTimers.current;
    return () => timers.forEach((timer) => clearTimeout(timer));
  }, []);
  // 개인 등급 슬라이더를 움직이면 화면에 바로 반영하고, 마지막 값을 서버에 저장한다.
  // 저장에 실패하면 안내를 보여 주고 서버 목록으로 되돌린다.
  // key(이용자 이메일 또는 group:그룹명)별로 마지막 저장만 실행되게 예약한다.
  function scheduleSave(key, save) {
    clearTimeout(accessTimers.current.get(key));
    accessTimers.current.set(
      key,
      setTimeout(() => {
        accessTimers.current.delete(key);
        save();
      }, ACCESS_SAVE_DELAY_MS),
    );
  }
  function changePersonLevel(person, level) {
    // 그룹원은 그룹 접근 범위보다 높게 설정할 수 없다. 범위까지만 올리고 안내한다(서버도 같은 규칙으로 거부).
    const limit = groups.find((group) => group.name === person.group)?.level;
    if (person.group && limit && level > limit) {
      setInviteNotice({
        tone: "warning",
        text: `${person.group} 그룹의 접근 범위(${accessLabel(limit)})보다 높게 설정할 수 없어요. 그룹 범위를 먼저 올려 주세요.`,
      });
      level = limit;
      if (person.level === limit) return;
    }
    // 그룹 슬라이더를 끄는 중이면 이 구성원의 기준 등급도 새 값으로 바꾼다.
    groupBaselines.current.get(person.group)?.set(person.email, level);
    setMembers((current) =>
      current.map((member) =>
        member.email === person.email ? { ...member, level } : member,
      ),
    );
    scheduleSave(person.email, () =>
      changeMemberAccess(person, level)
        .then(() =>
          setInviteNotice({
            tone: "success",
            text: `${person.name}님의 접근 범위를 ${accessLabel(level)}로 바꿨어요.`,
          }),
        )
        .catch((error) => {
          setInviteNotice({
            tone: "warning",
            text: invitationErrorMessage(error),
          });
          reloadMembers();
        }),
    );
  }
  // 그룹 슬라이더를 끄는 동안 구성원의 원래 등급. 범위를 낮췄다가 다시 올리면 원래 등급까지만 돌아간다. 저장하면 지운다.
  const groupBaselines = useRef(new Map());
  // 그룹 슬라이더는 그룹 접근 범위(그룹원 등급의 상한)를 바꾼다. 범위를 넘는 구성원만 범위로 낮추고 나머지는 그대로 둔다.
  // 거절·만료된 초대는 개인 슬라이더와 같이 건너뛴다. 아직 서버에 없는 그룹(화면에서 만든 그룹)은 화면에만 반영한다.
  function changeGroupLevel(group, groupMembers, level) {
    const setting = groups.find((item) => item.name === group);
    if (!groupBaselines.current.has(group)) {
      groupBaselines.current.set(
        group,
        new Map(
          groupMembers
            .filter((person) => !inactiveStatuses.includes(person.status))
            .map((person) => [person.email, person.level]),
        ),
      );
    }
    const baseline = groupBaselines.current.get(group);
    setGroups((current) =>
      current.map((item) => (item.name === group ? { ...item, level } : item)),
    );
    setMembers((current) =>
      current.map((person) =>
        baseline.has(person.email)
          ? { ...person, level: Math.min(baseline.get(person.email), level) }
          : person,
      ),
    );
    scheduleSave(`group:${group}`, () => {
      groupBaselines.current.delete(group);
      if (!setting?.id) return;
      changeGroupAccess(setting.id, level)
        .then(({ data }) =>
          setInviteNotice({
            tone: "success",
            text: `${group} 그룹의 접근 범위를 ${accessLabel(level)}로 바꿨어요.${
              data.loweredCount
                ? ` 범위를 넘던 구성원 ${data.loweredCount}명은 ${accessLabel(level)}로 낮췄어요.`
                : ""
            }`,
          }),
        )
        .catch((error) => {
          setInviteNotice({ tone: "warning", text: invitationErrorMessage(error) });
          reloadMembers();
        });
    });
  }
  const [deleting, setDeleting] = useState(false);
  // 이용 중이면 권한을 철회하고, 수락 전 초대면 취소한다. 삭제한 이용자는 화면에서 바로 빼고 서버 목록을 다시 불러온다.
  async function removePerson(person) {
    setDeleting(true);
    try {
      await deleteMember(person);
      clearTimeout(accessTimers.current.get(person.email));
      accessTimers.current.delete(person.email);
      setMembers((current) =>
        current.filter((member) => member.email !== person.email),
      );
      setInviteNotice({
        tone: "success",
        text:
          person.kind === "invitation"
            ? person.status === "초대 거절"
              ? `${person.name}님의 거절된 초대를 목록에서 삭제했어요.`
              : `${person.name}님에게 보낸 초대를 취소했어요.`
            : `${person.name}님은 이제 내 클론을 이용할 수 없어요.`,
      });
      closeModal();
      reloadMembers();
    } catch (error) {
      setInviteNotice({ tone: "warning", text: invitationErrorMessage(error) });
      closeModal();
      reloadMembers();
    } finally {
      setDeleting(false);
    }
  }
  const [groupName, setGroupName] = useState("");
  const [selectedEmail, setSelectedEmail] = useState(null);
  const [destination, setDestination] = useState("");
  const selectedPerson = members.find(
    (person) => person.email === selectedEmail,
  );
  function saveGroup(event) {
    event.preventDefault();
    const name = groupName.trim();
    if (
      !name ||
      groups.some(
        (group) =>
          group.name === name &&
          (modal === "group-create" || group.name !== selectedGroup),
      )
    )
      return;
    if (modal === "group-create") {
      setGroups((current) => [...current, { name, level: 1 }]);
      setExpandedGroups((current) => [...current, name]);
    } else {
      setGroups((current) =>
        current.map((group) =>
          group.name === selectedGroup ? { ...group, name } : group,
        ),
      );
      setMembers((current) =>
        current.map((person) =>
          person.group === selectedGroup ? { ...person, group: name } : person,
        ),
      );
      setExpandedGroups((current) =>
        current.map((group) => (group === selectedGroup ? name : group)),
      );
    }
    closeModal();
  }
  const closeModal = useCallback(() => setModal(null), []);
  function toggleGroup(group) {
    setExpandedGroups((groups) =>
      groups.includes(group)
        ? groups.filter((item) => item !== group)
        : [...groups, group],
    );
  }
  return (
    <>
      <main className="p-[34px_40px_48px] max-w-400 m-[0_auto] [&_>_p.ui-muted]:mb-8 [@media(max-width:_1100px)]:p-[28px_24px] [@media(max-width:_760px)]:p-[24px_20px] [@media(max-width:_760px)]:[&_h1]:text-[23px]">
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
        <Card>
          <div className="flex justify-between items-center gap-5 [&_h2]:m-0 [&_p]:m-[8px_0_20px]">
            <div>
              <h2>
                전체 {members.length}명 · 그룹 {groups.length}개
              </h2>
              <p className="ui-muted text-muted">
                그룹을 펼쳐 구성원을 확인하고 권한을 변경하세요.
              </p>
            </div>
            <Button
              variant="secondary"
              onClick={() => {
                setGroupName("");
                setModal("group-create");
              }}
            >
              ＋ 그룹 만들기
            </Button>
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
              <thead className="[&_th]:bg-green [&_th]:text-green-light">
                <tr>
                  {["이름", "이메일", "접근 범위", "상태"].map((title) => (
                    <th key={title}>{title}</th>
                  ))}
                  <th>
                    <span className="sr-only">이용자 메뉴</span>
                  </th>
                </tr>
              </thead>
              {[null, ...groups.map((group) => group.name)].map(
                (group, index) => {
                  const groupMembers = members.filter(
                    (person) => person.group === group,
                  );
                  const setting = groups.find((item) => item.name === group);
                  return (
                    <Fragment key={group ?? "ungrouped"}>
                      {group && (
                        <tbody>
                          <tr className="bg-[color-mix(in_srgb,var(--green)_20%,white)] font-semibold">
                            <td colSpan={2}>
                              <button
                                type="button"
                                className="flex items-center gap-3"
                                onClick={() => toggleGroup(group)}
                                aria-expanded={expandedGroups.includes(group)}
                                aria-controls={`members-${index}`}
                              >
                                <span
                                  className={`inline-flex transition-transform motion-reduce:transition-none ${expandedGroups.includes(group) ? "rotate-180" : "rotate-90"}`}
                                >
                                  <Icon name="chevron-up" size={18} />
                                </span>
                                {group}
                                <Badge>{groupMembers.length}명</Badge>
                              </button>
                            </td>
                            <td>
                              <AccessSlider
                                label={group}
                                value={setting?.level ?? 1}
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
                                aria-label={`${group} 그룹 수정`}
                                onClick={() => {
                                  setSelectedGroup(group);
                                  setGroupName(group);
                                  setModal("group-edit");
                                }}
                              >
                                ···
                              </button>
                            </td>
                          </tr>
                        </tbody>
                      )}
                      <tbody
                        id={`members-${index}`}
                        hidden={Boolean(
                          group && !expandedGroups.includes(group),
                        )}
                      >
                        {groupMembers.map((person) => (
                          <tr key={person.email}>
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
                                  setSelectedEmail(person.email);
                                  setDestination(person.group ?? "");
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
                },
              )}
            </table>
          </div>
        </Card>
        <Notice>
          정보이용자는 부여받은 최대 접근 등급 이하의 정보만 확인할 수 있어요.
        </Notice>
      </main>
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
              required
            />
            {groups.some(
              (group) =>
                group.name === groupName.trim() &&
                (modal === "group-create" || group.name !== selectedGroup),
            ) && (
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
                {modal === "group-create" ? "생성" : "저장"}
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
            <Button
              variant="danger"
              onClick={() => {
                setGroups((current) =>
                  current.filter((group) => group.name !== selectedGroup),
                );
                setMembers((current) =>
                  current.map((person) =>
                    person.group === selectedGroup
                      ? { ...person, group: null }
                      : person,
                  ),
                );
                setExpandedGroups((current) =>
                  current.filter((group) => group !== selectedGroup),
                );
                closeModal();
              }}
            >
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
            <Button variant="secondary" onClick={() => setModal("person-move")}>
              그룹 이동
            </Button>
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
                <option key={group.name} value={group.name}>
                  {group.name}
                </option>
              ))}
            </select>
          </label>
          <p className="text-[13px] text-muted">
            이동 후에도 개인별 접근 범위는 유지됩니다.
          </p>
          <div className="mt-6 flex gap-3 [&_.ui-button]:flex-1">
            <Button variant="secondary" onClick={closeModal}>
              취소
            </Button>
            <Button
              onClick={() => {
                setMembers((current) =>
                  current.map((person) =>
                    person.email === selectedEmail
                      ? { ...person, group: destination || null }
                      : person,
                  ),
                );
                if (destination)
                  setExpandedGroups((current) =>
                    current.includes(destination)
                      ? current
                      : [...current, destination],
                  );
                closeModal();
              }}
            >
              이동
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
            삭제하면 더 이상 나의 AI 클론을 이용할 수 없습니다.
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
