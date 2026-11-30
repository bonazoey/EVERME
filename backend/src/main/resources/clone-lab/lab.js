// 소유자 실험 화면과 정보이용자 화면에서 사용하는 클라이언트 코드다.
(() => {
  'use strict';

  // 현재 페이지가 소유자용 대화·분석 화면인지 구분한다.
  const owner = document.body.dataset.view === 'owner';

  // 선택한 사용자·대화·프로필과 비동기 작업 상태를 보관한다.
  const state = {
    catalog: null,
    memberEmail: '',
    batch: null,
    profile: null,
    domain: 'emotion',
    session: null,
    busy: false,
    run: {},
    timer: null,
    progressKey: ''
  };

  // 원문을 HTML에 표시할 때 변환할 특수문자 목록이다.
  const htmlEscapes = {
    '&': '&amp;',
    '<': '&lt;',
    '>': '&gt;',
    '"': '&quot;',
    "'": '&#39;'
  };

  // 서버의 답변 출처 코드를 화면에 표시할 이름으로 변환한다.
  const stages = {
    VIEWER_RAG: '본인 대화방 RAG',
    CHAT_CONTEXT: '현재 대화 컨텍스트',
    SUMMARY: '이전 대화 요약',
    SESSION_RAG: '세션 메시지 RAG',
    CONTEXT: '세션 메시지 RAG',
    MEMORY: '장기기억 RAG',
    PROFILE: '성향에 따른 추정',
    INSUFFICIENT: '정보 부족'
  };

  // 대화 배치의 처리 상태를 화면용 문구로 변환한다.
  const batchLabels = {
    generated: '생성됨',
    analyzed: '분석됨',
    saved: '저장됨'
  };

  // 자동 실행 상태별 안내 문구를 보관한다.
  const runLabels = {
    running: '자동 테스트 진행 중',
    stopping: '현재 생성·분석·저장 단계 완료 후 중단합니다',
    paused: '자동 테스트 일시 정지',
    failed: '자동 테스트 실패 · 재개 가능',
    completed: '1000쌍 처리 완료'
  };

  // 생성 작업과 분석 작업의 현재 단계를 표시한다.
  const phaseLabels = {
    generating: '생성 중',
    waiting: '대기',
    completed: '완료',
    analyzing: '분석 중',
    ready_to_save: '저장 대기',
    saving: '저장 중'
  };

  // 요소별 가중치 상한에 해당하는 반영 속도 이름이다.
  const speedLabels = { 10: '빠름', 20: '중간', 40: '느림' };

  // 출처 자료가 조회·전달·인용됐는지를 설명한다.
  const evidenceStatuses = {
    USED: '답변에 인용',
    PROVIDED: '전달됨 · 인용 안 함',
    EMPTY: '결과 없음',
    NOT_CHECKED: '조회 안 함'
  };

  // 정보이용자 대화 문맥과 소유자 정보를 서로 다른 그룹으로 표시한다.
  const evidenceGroups = [
    {
      label: '정보이용자 대화 정보',
      description: '대화의 문맥을 유지하는 자료입니다.',
      types: ['CHAT_CONTEXT', 'SUMMARY', 'VIEWER_RAG']
    },
    {
      label: '대변인 정보',
      description: '소유자의 기억과 성향을 확인하는 자료입니다.',
      types: ['SESSION_RAG', 'CONTEXT', 'MEMORY', 'PROFILE']
    }
  ];

  // ID로 화면 요소를 찾는다.
  function $(id) {
    return document.getElementById(id);
  }

  // 빈 문자열·false·0 등 기존 OR 기본값 처리에서 비어 있다고 보던 값을 대체한다.
  function valueOrDefault(value, fallback) {
    if (value) {
      return value;
    }
    return fallback;
  }

  // null과 undefined만 기본값으로 바꿔 유효한 0점과 false를 보존한다.
  function missingOrDefault(value, fallback) {
    if (value === null) {
      return fallback;
    }
    if (value === undefined) {
      return fallback;
    }
    return value;
  }

  // 사용자 발언 등 외부 문자열이 HTML로 실행되지 않도록 이스케이프한다.
  function esc(value) {
    const text = String(missingOrDefault(value, ''));
    return text.replace(/[&<>"']/g, character => htmlEscapes[character]);
  }

  // 점수는 소수 둘째 자리까지, 근거가 없는 값은 미확인으로 표시한다.
  function number(value) {
    if (value === null) {
      return '미확인';
    }
    if (value === undefined) {
      return '미확인';
    }
    return Number(value).toFixed(2).replace(/\.00$/, '');
  }

  // 선택한 사용자에 해당하는 API 경로를 만든다.
  function memberPath() {
    return '/members/' + encodeURIComponent(state.memberEmail);
  }

  // 소유자 화면에서는 본인, 정보이용자 화면에서는 선택한 이용자를 반환한다.
  function viewerEmail() {
    if (owner) {
      return state.memberEmail;
    }
    if ($('actor').value) {
      return $('actor').value;
    }
    return state.memberEmail;
  }

  // 현재 정보이용자와 클론 사이의 대화 이력 조회 경로를 만든다.
  function historyPath() {
    return memberPath() + '/sessions/current?viewerEmail=' + encodeURIComponent(viewerEmail());
  }

  // 공통 API 접두사·JSON 전송·오류 처리를 적용해 서버를 호출한다.
  async function api(path, method = 'GET', body) {
    // 요청 옵션과 서버 응답을 순서대로 구성한다.
    const options = { method, headers: {} };
    let response;
    let data;
    let message;

    if (body !== undefined) {
      options.headers['Content-Type'] = 'application/json';
      options.body = JSON.stringify(body);
    }

    response = await fetch('/api/lab' + path, options);
    try {
      data = await response.json();
    } catch (error) {
      data = { message: '서버 응답을 읽을 수 없습니다.' };
    }

    if (!response.ok) {
      message = valueOrDefault(data.message, `요청 실패 (${response.status})`);
      throw new Error(message);
    }
    return data;
  }

  // 화면 상단에 진행 안내 또는 오류 메시지를 표시한다.
  function notice(text, error = false) {
    $('notice').textContent = text;
    $('notice').classList.toggle('error', error);
  }

  // 같은 활성 조건을 사용하는 입력창과 버튼의 비활성 상태를 함께 바꾼다.
  function disableElements(ids, disabled) {
    for (const id of ids) {
      $(id).disabled = disabled;
    }
  }

  // 선택 상태와 자동 실행 상태에 맞춰 화면 조작 가능 여부를 갱신한다.
  function controls() {
    // 미완료 파이프라인은 일시 정지·실패 상태여도 수동 변경을 잠근다.
    const running = ['running', 'stopping'].includes(state.run.status);
    const resumable = ['paused', 'failed'].includes(state.run.status);
    const exists = Boolean(state.memberEmail);
    let unfinished = false;
    let locked = state.busy;
    let manualDisabled = true;
    let runDisabled = true;
    let analyzeDisabled = true;
    let saveDisabled = true;

    if (state.run.mode === 'single-session-pipeline-v1') {
      unfinished = resumable;
    }
    if (running) {
      locked = true;
    }
    if (unfinished) {
      locked = true;
    }
    if (!locked) {
      manualDisabled = !exists;
      runDisabled = !exists;
      if (resumable) {
        runDisabled = true;
      }
      if (state.batch) {
        analyzeDisabled = state.batch.status === 'saved';
        saveDisabled = state.batch.status !== 'analyzed';
      }
    }

    $('user').disabled = state.busy;
    if (owner) {
      disableElements(['generate', 'owner-message', 'owner-send'], manualDisabled);
      $('run').disabled = runDisabled;
      $('append').disabled = true;
      if (!locked) {
        $('append').disabled = !state.batch;
      }
      $('analyze').disabled = analyzeDisabled;
      $('save').disabled = saveDisabled;
      $('stop').disabled = true;
      $('resume').disabled = true;
      $('export').disabled = true;
      if (!state.busy) {
        $('stop').disabled = state.run.status !== 'running';
        $('resume').disabled = !resumable;
        $('export').disabled = !exists;
      }
      disableElements(['open-create', 'batch'], state.busy);
      $('topic').disabled = locked;
      return;
    }

    $('actor').disabled = state.busy;
    disableElements(['new-session', 'batch', 'question', 'send'], true);
    if (!state.busy) {
      disableElements(['new-session', 'batch'], !exists);
      disableElements(['question', 'send'], !state.session);
    }
  }

  // 중복 실행을 막고 비동기 작업 전후의 안내와 버튼 상태를 관리한다.
  async function action(label, fn) {
    if (state.busy) {
      return;
    }
    state.busy = true;
    controls();
    notice(label);
    try {
      await fn();
    } catch (error) {
      notice(error.message, true);
    } finally {
      state.busy = false;
      controls();
    }
  }

  // 사용자 목록을 불러오고 저장된 선택 또는 새로 생성한 사용자를 선택한다.
  async function loadMembers(selected) {
    // 두 선택 상자에서 함께 사용하는 사용자 옵션과 선택 가능 여부다.
    const users = await api('/members');
    const options = users.map(user => `<option value="${esc(user.email)}">${esc(user.name)}</option>`).join('');
    const available = users.some(user => String(user.email) === String(selected));

    $('user').innerHTML = '<option value="">사용자를 선택하세요</option>' + options;
    if (!owner) {
      $('actor').innerHTML = '<option value="">자기 클론 테스트</option>' + options;
    }
    if (!selected) {
      return;
    }
    if (available) {
      $('user').value = selected;
      await selectMember(selected);
    }
  }

  // 사용자를 바꾸고 해당 화면의 프로필·대화·실행 상태를 불러온다.
  async function selectMember(id) {
    // 정보이용자 화면에서 복구할 현재 대화 이력이다.
    let history;

    clearTimeout(state.timer);
    state.memberEmail = id;
    state.batch = null;
    state.profile = null;
    state.session = null;
    state.run = {};

    if (owner) {
      $('owner-message').value = '';
    }
    if (!id) {
      if (owner) {
        $('conversation').innerHTML = '';
        renderElements();
      } else {
        $('chat').innerHTML = '';
        $('evidence').innerHTML = '';
      }
      controls();
      return;
    }

    localStorage.setItem('everme-lab-user', id);
    if (owner) {
      state.profile = await api(memberPath() + '/profile');
      await loadBatches();
      await pollRun();
      renderElements();
      notice('주제를 입력해 대화를 생성하거나 기존 배치를 선택하세요.');
    } else {
      await loadBatches();
      history = await api(historyPath());
      if (history.sessionId) {
        state.session = history;
        $('batch').value = valueOrDefault(history.batchId, '');
        renderHistory();
        notice('이전 클론 대화를 불러왔습니다.');
      } else {
        await newSession();
      }
      $('clone-title').textContent = $('user').selectedOptions[0].textContent + '의 클론';
    }
    controls();
  }

  // 배치 한 건을 선택 상자에 표시할 HTML로 만든다.
  function batchOption(batch) {
    const topic = valueOrDefault(batch.topic, '주제 미정 · 10쌍 후 자동 확정');
    return `<option value="${esc(batch.id)}">${esc(topic.slice(0, 32))} · ${batchLabels[batch.status]}</option>`;
  }

  // 사용자 대화 목록을 갱신하고 기존 선택을 가능한 한 유지한다.
  async function loadBatches(preferred) {
    // 화면 종류에 따른 목록과 우선 선택할 배치 ID다.
    const batches = await api(memberPath() + '/batches');
    let available = batches;
    let previous = preferred;
    let placeholder = '<option value="">대화 배치를 선택하세요</option>';

    if (!owner) {
      available = batches.filter(batch => batch.status === 'saved');
      placeholder = '<option value="">최근 문맥부터 검색</option>';
    }
    if (!previous) {
      previous = state.batch?.id;
    }
    if (!previous) {
      previous = $('batch').value;
    }
    $('batch').innerHTML = placeholder + available.map(batchOption).join('');

    if (previous) {
      if (available.some(batch => String(batch.id) === String(previous))) {
        $('batch').value = previous;
      } else if (owner) {
        if (available.length > 0) {
          $('batch').value = available[0].id;
        }
      }
    } else if (owner) {
      if (available.length > 0) {
        $('batch').value = available[0].id;
      }
    }

    if (!owner) {
      return;
    }
    if ($('batch').value) {
      await loadBatch($('batch').value);
    } else {
      state.batch = null;
      $('conversation').innerHTML = `
        <div class="empty">
          <h3>아직 대화가 없습니다.</h3>
          <p>아래에 직접 이야기를 입력하거나 10개 대화를 생성하세요.</p>
        </div>`;
      $('turn-count').textContent = '0';
    }
  }

  // 선택한 배치의 원문·분석 결과를 읽어 화면을 갱신한다.
  async function loadBatch(id) {
    // 조회가 끝나기 전에는 기존 선택 상태를 유지한다.
    let batch = null;
    if (id) {
      batch = await api(memberPath() + '/batches/' + id);
    }
    state.batch = batch;
    if (state.batch) {
      $('topic').value = state.batch.topic;
    }
    renderConversation();
    renderElements();
    controls();
  }

  // 사용자·AI의 원문 대화 한 쌍을 화면용 말풍선으로 만든다.
  function conversationPair(turn) {
    return `
      <article class="turn user">
        <div class="turn-label">
          <span>사용자 · ${turn.ordinal}</span>
          <span>${esc(String(turn.id).slice(0, 8))}</span>
        </div>
        <div class="bubble owner">${esc(turn.user_text)}</div>
      </article>
      <article class="turn assistant">
        <div class="turn-label">대화 상대</div>
        <div class="bubble">${esc(turn.assistant_text)}</div>
      </article>`;
  }

  // 소유자 화면에 전체 대화 원문과 대화 쌍 수를 표시한다.
  function renderConversation() {
    const turns = valueOrDefault(state.batch?.turns, []);
    $('turn-count').textContent = turns.length + '쌍';
    $('conversation').innerHTML = turns.map(conversationPair).join('');
  }

  // 저장값 또는 저장 전 관찰값을 막대 한 줄로 만든다.
  function scoreRow(label, score, description, preview = false) {
    let rowClass = 'score-row';
    let fillClass = 'score-fill';

    if (preview) {
      rowClass += ' score-row-preview';
      fillClass += ' score-fill-preview';
    }
    return `
      <div class="${rowClass}">
        <span class="score-row-label">${label} ${number(score)}</span>
        <div class="score-track" role="img" aria-label="${esc(description)}: ${number(score)}">
          <div class="${fillClass}" style="--score:${Number(score)}%"></div>
        </div>
      </div>`;
  }

  // 개별 요소의 저장 점수·관찰값·근거·반영 정책을 구성한다.
  function elementCard(element, points, observations, pending, draft, lastSaved, sources) {
    // 점수와 관찰 결과, 저장 시 변화량을 비교하기 위한 자료다.
    const point = points[element.code];
    const observation = observations.find(item => item.code === element.code);
    const score = point?.score;
    let reason = valueOrDefault(observation?.reason, valueOrDefault(point?.reason, '아직 관찰 근거가 없습니다.'));
    let sourceIds = valueOrDefault(observation?.sourceIds, valueOrDefault(point?.sourceIds, []));
    let changes = [];
    let change;
    let initial = false;
    let preview = false;
    let displayScore = score;
    let barLabel = 'DB 저장값';
    let rowLabel = 'DB';
    let numbers = `DB 저장값 ${number(score)}`;
    let bars;
    let previewHelp = '';
    let changeHtml = '';
    let deltaLabel = '';
    let observationStrength = '';

    if (score === null) {
      initial = true;
    }
    if (score === undefined) {
      initial = true;
    }
    if (!draft) {
      changes = valueOrDefault(lastSaved?.changes, state.batch?.analysis?.changes);
      change = changes?.find(item => item.code === element.code);
    }
    if (pending) {
      preview = Boolean(observation);
    }
    if (initial) {
      displayScore = 50;
      barLabel = '초기 기준값 · 분석 전';
      rowLabel = '초기';
      numbers = '초기 기준값 50 · 분석 전';
    }
    if (observation) {
      numbers += ` · 이번 분석 ${number(observation.score)}`;
      observationStrength = ' · 이번 근거 강도 ' + observation.strength;
      if (pending) {
        numbers += ' (저장 전)';
      }
    }

    bars = scoreRow(rowLabel, displayScore, barLabel);
    if (preview) {
      bars += scoreRow('저장 전', observation.score, '이번 분석값 · 저장 전', true);
      previewHelp = '<p><b>위 초록 막대는 저장값·초기 기준값, 아래 파란 막대는 저장 전 분석값입니다. 저장하면 누적값에 반영됩니다.</b></p>';
    }
    if (change) {
      if (change.delta === null) {
        deltaLabel = '최초 확인';
      } else {
        if (change.delta > 0) {
          deltaLabel = '+';
        }
        deltaLabel += number(change.delta);
      }
      changeHtml = `<p><b>이 배치 저장 결과</b> · 이전 ${number(change.previous)} → 저장 ${number(change.stored)} · 변화 ${deltaLabel}</p>`;
    }

    return `
      <details class="element">
        <summary>
          <div class="element-heading">
            <span>${esc(element.label)}</span>
            <span class="numbers">${numbers}</span>
          </div>
          <div class="score-comparison">${bars}</div>
        </summary>
        <div class="element-body">
          ${previewHelp}
          ${changeHtml}
          <p>${esc(element.definition)}</p>
          <p>${esc(element.boundary)}</p>
          <div class="anchors">
            ${Object.entries(element.anchors).map(([value, text]) => `<span><b>${value}</b><br>${esc(text)}</span>`).join('')}
          </div>
          <p><b>판단 근거</b> · ${esc(reason)}</p>
          ${sourceIds.map(id => `<p>↳ ${esc(valueOrDefault(sources[id], '다른 저장 배치의 근거'))} <small>${esc(id)}</small></p>`).join('')}
          <p>반영 속도 ${speedLabels[element.updatePolicy.maxWeight]} · 상한 ${element.updatePolicy.maxWeight}</p>
          <p>${esc(element.updatePolicy.rationale)}</p>
          <p>저장 가중치 ${valueOrDefault(point?.weight, 0)}${observationStrength}</p>
          <p>제외: ${esc(element.exclude)}</p>
        </div>
      </details>`;
  }

  // 선택한 영역의 분석 요소와 저장 전후 비교 막대를 표시한다.
  function renderElements() {
    // 현재 영역·프로필·분석 구간에서 표시할 자료를 선택한다.
    const points = valueOrDefault(state.profile?.elements, {});
    const segments = valueOrDefault(state.batch?.analysis?.segments, []);
    const draft = segments.find(segment => segment.status === 'analyzed');
    const lastSaved = segments.filter(segment => segment.status === 'saved').at(-1);
    const analysis = valueOrDefault(draft?.analysis, valueOrDefault(state.batch?.analysis, {}));
    const observations = valueOrDefault(analysis.observations, []);
    const storedCount = Object.values(points).filter(point => point.score !== null).length;
    const turns = valueOrDefault(state.batch?.turns, []);
    const sources = Object.fromEntries(turns.map(turn => [turn.id, turn.user_text]));
    let domain;
    let pending = Boolean(draft);

    if (!state.catalog) {
      return;
    }
    domain = state.catalog.domains.find(item => item.code === state.domain);
    if (state.batch?.status === 'analyzed') {
      pending = true;
    }

    $('coverage').textContent = `DB 저장 ${storedCount}/140개`;
    if (pending) {
      $('coverage').textContent = `이번 분석 ${observations.length}개 · DB 저장 ${storedCount}/140개`;
    }
    $('domains').innerHTML = state.catalog.domains.map(item => `
      <button type="button" data-domain="${item.code}" aria-pressed="${item.code === state.domain}">
        ${esc(item.label)}
      </button>`).join('');
    $('elements').innerHTML = domain.elements.map(element =>
      elementCard(element, points, observations, pending, draft, lastSaved, sources)
    ).join('');
  }

  // 자동 실행의 생성·분석·저장 진행률과 시간·토큰을 표시한다.
  function renderRun(run, pipeline) {
    // 이전 실행 형식의 배치 수와 현재 형식의 쌍 수를 구분한다.
    let progress = valueOrDefault(run.completedBatches, 0) * 10;
    let count = progress + ' / 1000쌍';
    let details = '';
    let elapsed = missingOrDefault(run.llmElapsedMs, missingOrDefault(run.elapsedMs, 0));

    if (pipeline) {
      progress = valueOrDefault(run.savedPairs, 0);
      count = `생성 ${valueOrDefault(run.generatedPairs, 0)} · 분석 ${valueOrDefault(run.analyzedPairs, 0)} · 저장 ${progress} / 1000쌍`;
      details = `생성 작업: ${valueOrDefault(phaseLabels[run.generationPhase], run.generationPhase)} · `;
      details += `분석 작업: ${valueOrDefault(phaseLabels[run.analysisPhase], run.analysisPhase)} · `;
      details += `실제 실행 ${Math.round(valueOrDefault(run.wallElapsedMs, 0) / 1000)}초 · `;
    }
    details += `LLM 호출 합계 ${Math.round(elapsed / 1000)}초 · `;
    details += `입력 ${valueOrDefault(run.inputTokens, 0).toLocaleString()} / 출력 ${valueOrDefault(run.outputTokens, 0).toLocaleString()} 토큰 · `;
    details += `캐시 ${valueOrDefault(run.cachedTokens, 0).toLocaleString()} 토큰 · 재시도 ${valueOrDefault(run.retryCount, 0)}회`;
    if (run.error) {
      details += ' · ' + run.error;
    }

    $('run-panel').hidden = !run.status;
    $('run-state').textContent = valueOrDefault(runLabels[run.status], '');
    $('run-count').textContent = count;
    $('progress').value = progress;
    $('run-metrics').textContent = details;
  }

  // 자동 실행의 저장 진행이 달라지면 프로필과 대화 목록을 다시 읽는다.
  async function refreshRunResults(run) {
    state.profile = await api(memberPath() + '/profile');
    await loadBatches(run.batchId);
    renderElements();
  }

  // 폴링 중 오류를 알리고 다음 상태 조회를 예약한다.
  function handlePollError(error) {
    notice(error.message, true);
    state.timer = setTimeout(retryPoll, 5000);
  }

  // 재시도 폴링 실패는 기존 동작처럼 화면 오류로 다시 전파하지 않는다.
  function retryPoll() {
    pollRun().catch(() => {});
  }

  // 예약된 자동 실행 상태 조회를 시작한다.
  function scheduledPoll() {
    pollRun().catch(handlePollError);
  }

  // 자동 실행 상태를 주기적으로 읽고 진행 중인 화면을 갱신한다.
  async function pollRun() {
    // 조회 도중 사용자 선택이 바뀌면 이전 사용자의 응답을 버린다.
    const user = state.memberEmail;
    let run;
    let pipeline;
    let progressKey;

    if (!owner) {
      return;
    }
    if (!state.memberEmail) {
      return;
    }
    run = await api(memberPath() + '/runs/current');
    if (user !== state.memberEmail) {
      return;
    }
    state.run = run;
    pipeline = run.mode === 'single-session-pipeline-v1';
    progressKey = [user, run.runId, run.generatedPairs, run.analyzedPairs, run.savedPairs, run.status].join(':');
    renderRun(run, pipeline);

    if (pipeline) {
      if (state.progressKey !== progressKey) {
        state.progressKey = progressKey;
        await refreshRunResults(run);
      }
    }
    controls();
    if (['running', 'stopping'].includes(run.status)) {
      state.timer = setTimeout(scheduledPoll, 2500);
    } else if (['completed', 'paused', 'failed'].includes(run.status)) {
      await refreshRunResults(run);
    }
  }

  // 응답의 토큰 사용량과 호출 시간을 한 줄 안내로 만든다.
  function metrics(value) {
    if (!value) {
      return '';
    }
    return ` · ${valueOrDefault(value.inputTokens, 0)} 입력 / ${valueOrDefault(value.outputTokens, 0)} 출력 토큰 · ${(value.elapsedMs / 1000).toFixed(1)}초`;
  }

  // 선택한 클론·정보이용자로 새 대화방을 만든다.
  async function newSession() {
    const request = {
      batchId: valueOrDefault($('batch').value, null),
      viewerEmail: viewerEmail()
    };
    state.session = await api(memberPath() + '/sessions', 'POST', request);
    renderHistory();
    notice('새 클론 대화를 시작했습니다.');
    controls();
  }

  // 정보이용자의 질문과 클론 답변을 출처 선택 버튼과 함께 만든다.
  function bubble(question, response, index) {
    let inferred = '';
    if (response.inferred) {
      inferred = ' · 추정한 답변';
    }
    return `
      <article class="turn user">
        <div class="turn-label">정보이용자</div>
        <div class="bubble owner">${esc(question)}</div>
      </article>
      <article class="turn assistant">
        <div class="turn-label">클론</div>
        <div class="bubble">${esc(response.answer)}</div>
        <p class="answer-stage">${esc(valueOrDefault(stages[response.stage], response.stage))}${inferred}</p>
        <button class="quiet evidence-button" data-evidence-index="${index}" type="button">출처·판단 근거 보기</button>
      </article>`;
  }

  // 정보이용자 대화 이력과 마지막 답변의 출처를 표시한다.
  function renderHistory() {
    const messages = valueOrDefault(state.session?.messages, []);

    if (messages.length > 0) {
      $('chat').innerHTML = messages.map((message, index) => bubble(message.question, message.response, index)).join('');
      renderEvidence(messages.at(-1).response);
    } else {
      $('chat').innerHTML = `
        <div class="empty">
          <h3>질문을 보내 대화를 시작하세요.</h3>
          <p>대화 문맥·요약 → 최근 대화 RAG → 장기기억 RAG → 분석 추정</p>
        </div>`;
      $('evidence').innerHTML = '<p class="muted">첫 답변을 기다리고 있습니다.</p>';
    }
    $('chat').scrollTop = $('chat').scrollHeight;
  }

  // 출처 유형별로 실제 조회·인용 상태를 표시한다.
  function evidenceRoute(route) {
    let className = 'evidence-route';
    if (route.status === 'USED') {
      className += ' used';
    }
    return `
      <li class="${className}">
        <strong>${esc(valueOrDefault(stages[route.type], route.type))}</strong>
        <span>${esc(valueOrDefault(evidenceStatuses[route.status], route.status))} · ${valueOrDefault(Number(route.citedCount), 0)}/${valueOrDefault(Number(route.availableCount), 0)}개 인용</span>
      </li>`;
  }

  // 정보이용자·대변인별로 출처 조회 현황을 묶는다.
  function evidenceRouteGroup(group, routes) {
    const items = routes.filter(route => group.types.includes(route.type)).map(evidenceRoute).join('');
    return `
      <section class="evidence-route-group">
        <h4>${group.label}</h4>
        <p class="muted">${group.description}</p>
        <ul class="evidence-routes">${items}</ul>
      </section>`;
  }

  // 인용 자료의 대화방·원문·요약 구간 위치를 설명한다.
  function sourceLocation(source) {
    const parts = [];
    if (source.sessionId) {
      parts.push(`대화방 ${source.sessionId}`);
    }
    if (source.messageId) {
      parts.push(`대화 쌍 ${source.messageId}`);
    }
    if (source.segment) {
      parts.push(`요약 구간 ${source.segment}`);
    }
    if (source.startMessageId) {
      parts.push(`원문 ${source.startMessageId}~${source.endMessageId}`);
    }
    if (source.role) {
      parts.push(`발화 ${source.role}`);
    }
    return parts.join(' · ');
  }

  // 실제 인용한 원문·요약·프로필 값과 검색 유사도를 카드로 표시한다.
  function sourceCard(source) {
    // 출처 종류에 따라 선택적으로 추가할 설명 영역이다.
    const location = sourceLocation(source);
    const excerpt = valueOrDefault(source.content, valueOrDefault(source.summary, valueOrDefault(source.value?.reason, '')));
    let locationHtml = '';
    let scopeHtml = '';
    let valueHtml = '';
    let excerptHtml = '';
    let similarityHtml = '';

    if (location) {
      locationHtml = ' · ' + esc(location);
    }
    if (source.scope === 'VIEWER_CONVERSATION') {
      scopeHtml = '<p class="source-scope">정보이용자 대화 문맥 · 소유자 사실 확인 자료가 아닙니다.</p>';
    }
    if (source.type === 'PROFILE') {
      valueHtml = `<p>요소 ${esc(source.id)} · 점수 ${esc(number(source.value?.score))} · 가중치 ${esc(missingOrDefault(source.value?.weight, 0))}</p>`;
    }
    if (excerpt) {
      excerptHtml = `<blockquote>${esc(excerpt)}</blockquote>`;
    }
    if (typeof source.similarity === 'number') {
      similarityHtml = `<p class="muted">검색 유사도 ${source.similarity.toFixed(3)} · 사실 신뢰도와 다릅니다.</p>`;
    }
    return `
      <article class="source-card">
        <strong>${esc(valueOrDefault(stages[source.type], source.type))}</strong>
        <p class="muted">${esc(source.id)}${locationHtml}</p>
        ${scopeHtml}${valueHtml}${excerptHtml}${similarityHtml}
      </article>`;
  }

  // 선택한 답변의 판단 근거·출처 현황·도구 호출 상세를 표시한다.
  function renderEvidence(response) {
    // 이전 답변에 provenance가 없으면 기존 안내 문구를 사용한다.
    const routes = valueOrDefault(response.provenance?.routes, []);
    const sources = valueOrDefault(response.provenance?.sources, []);
    const trace = valueOrDefault(response.trace, []);
    const reason = valueOrDefault(response.reason, '이전 답변에는 판단 근거 요약이 기록되지 않았습니다.');
    const evidenceIds = valueOrDefault(response.evidenceIds, []);
    let inferred = '';
    let routesHtml = '<p class="muted">이전 답변에는 출처 구분이 기록되지 않았습니다.</p>';
    let sourcesHtml = sources.map(sourceCard).join('');
    let traceHtml;

    if (response.inferred) {
      inferred = ' · 추정';
    }
    if (routes.length > 0) {
      routesHtml = '<h3>자료 확인 현황</h3>';
      routesHtml += evidenceGroups.map(group => evidenceRouteGroup(group, routes)).join('');
    }
    if (!sourcesHtml) {
      sourcesHtml = `<p>${esc(valueOrDefault(evidenceIds.join(', '), '인용한 자료 없음'))}</p>`;
    }
    traceHtml = trace.map(item => `
      <details>
        <summary>${esc(item.tool)} · 호출 상세</summary>
        <pre>${esc(JSON.stringify(item, null, 2))}</pre>
      </details>`).join('');

    $('evidence').innerHTML = `
      <p><strong>${esc(valueOrDefault(stages[response.stage], response.stage))}</strong>${inferred}</p>
      <h3>판단 근거</h3>
      <p class="answer-reason">${esc(reason)}</p>
      <p class="muted">모델이 작성한 근거 요약입니다. 아래 인용 자료와 함께 확인하세요.</p>
      ${routesHtml}
      <h3>실제 인용 출처</h3>
      ${sourcesHtml}
      ${traceHtml}
      <p class="muted">${esc(metrics(response.metrics))}</p>`;
  }

  // 소유자가 직접 입력한 발언을 저장하고 AI 응답을 표시한다.
  async function sendOwnerMessage() {
    const content = $('owner-message').value;
    const request = {
      batchId: valueOrDefault(state.batch?.id, null),
      topic: valueOrDefault($('topic').value, null),
      content
    };
    let batch;

    if (!content.trim()) {
      return;
    }
    await action('메시지를 보내고 AI의 답변을 기다리는 중…', async () => {
      batch = await api(memberPath() + '/messages', 'POST', request);
      await loadBatches(batch.id);
      $('owner-message').value = '';
      $('conversation').scrollTop = $('conversation').scrollHeight;
      notice('메시지와 AI 답변을 저장했습니다. 분석 버튼으로 직접 쓴 발언도 분석할 수 있습니다.' + metrics(batch.metrics));
    });
  }

  // 사용자 생성 폼을 표시한다.
  function openCreateDialog() {
    $('create-notice').textContent = '';
    $('create-dialog').showModal();
  }

  // 사용자 생성 폼을 닫는다.
  function closeCreateDialog() {
    $('create-dialog').close();
  }

  // 이름과 인물 설정으로 테스트 사용자를 생성한다.
  async function createMember() {
    $('create').disabled = true;
    $('create-notice').classList.remove('error');
    $('create-notice').textContent = '고정 인물과 140개 정답 요소를 만드는 중입니다…';
    await action('고정 가상 인물과 140개 정답 요소를 만드는 중…', async () => {
      try {
        const user = await api('/members', 'POST', {
          email: $('email').value,
          name: $('name').value,
          seed: $('seed').value
        });
        $('create-dialog').close();
        await loadMembers(user.email);
        notice('가상 인물을 만들었습니다. 대화 주제를 입력하세요.' + metrics(user.metrics));
      } catch (error) {
        $('create-notice').textContent = error.message;
        $('create-notice').classList.add('error');
        throw error;
      } finally {
        $('create').disabled = false;
      }
    });
  }

  // 새 주제로 테스트 대화 10쌍만 생성한다.
  async function generateDialogue() {
    await action('10쌍의 대화를 생성하는 중… 분석은 실행하지 않습니다.', async () => {
      const batch = await api(memberPath() + '/batches', 'POST', { topic: $('topic').value });
      await loadBatches(batch.id);
      notice('10쌍을 생성했습니다. 분석 버튼으로 분석을 시작하세요.' + metrics(batch.metrics));
    });
  }

  // 선택한 주제의 기존 대화에 10쌍을 추가한다.
  async function appendDialogue() {
    await action('같은 주제로 대화 10쌍을 이어서 생성하는 중…', async () => {
      const batch = await api(memberPath() + '/batches/' + state.batch.id + '/turns', 'POST');
      await loadBatches(batch.id);
      $('conversation').scrollTop = $('conversation').scrollHeight;
      notice(`‘${batch.topic}’ 주제로 10쌍을 추가했습니다. 총 ${batch.turns.length}쌍입니다. 다시 분석해 주세요. 기존 DB 저장값은 유지됩니다.` + metrics(batch.metrics));
    });
  }

  // 선택한 대화를 분석하되 프로필 저장은 따로 실행한다.
  async function analyzeDialogue() {
    await action('사용자 발언을 근거로 분석하는 중…', async () => {
      const batch = await api(memberPath() + '/batches/' + state.batch.id + '/analysis', 'POST');
      await loadBatches(batch.id);
      notice('분석을 완료했습니다. 아직 프로필에는 반영하지 않았습니다.' + metrics(batch.analysis?.metrics));
    });
  }

  // 분석 초안을 누적 프로필에 저장하고 비교 막대를 갱신한다.
  async function saveAnalysis() {
    await action('기존 데이터와 관찰값을 서버에서 계산·검증한 뒤 저장하는 중…', async () => {
      state.profile = await api(memberPath() + '/batches/' + state.batch.id + '/save', 'POST');
      await loadBatches(state.batch.id);
      renderElements();
      notice('프로필을 갱신하고 기억을 저장했습니다.' + metrics(state.profile.metrics));
    });
  }

  // 한 대화방에서 생성·분석·저장을 병행하는 1000쌍 테스트를 시작한다.
  async function startRun() {
    await action('1000쌍 자동 테스트를 시작하는 중…', async () => {
      state.run = await api(memberPath() + '/runs', 'POST', { topic: $('topic').value });
      await pollRun();
      notice('한 대화에 이어서 생성하며 10쌍마다 분석·저장합니다.');
    });
  }

  // 진행 중인 자동 실행에 현재 작업 후 중단을 요청한다.
  async function stopRun() {
    await action('중단을 요청하는 중…', async () => {
      state.run = await api(memberPath() + '/runs/current/stop', 'POST');
      notice('현재 배치가 완료되면 중단합니다.');
    });
  }

  // 저장된 체크포인트부터 자동 실행을 재개한다.
  async function resumeRun() {
    await action('자동 테스트를 재개하는 중…', async () => {
      state.run = await api(memberPath() + '/runs/current/resume', 'POST');
      await pollRun();
      notice('마지막 미완료 배치부터 이어갑니다.');
    });
  }

  // 현재 실험 결과를 JSON 파일로 내려받는다.
  async function exportResults() {
    await action('결과를 내보내는 중…', async () => {
      const result = await api(memberPath() + '/export');
      const url = URL.createObjectURL(new Blob([JSON.stringify(result, null, 2)], { type: 'application/json' }));
      const link = document.createElement('a');

      link.href = url;
      link.download = 'everme-lab-' + state.memberEmail + '.json';
      link.click();
      setTimeout(() => URL.revokeObjectURL(url), 1000);
      notice('실험 결과와 평가 지표를 내보냈습니다.');
    });
  }

  // 선택한 클론에게 질문을 보내고 최신 대화 이력을 다시 읽는다.
  async function sendQuestion() {
    const question = $('question').value;
    await action('클론이 기억과 근거를 확인하고 있습니다…', async () => {
      await api(memberPath() + '/questions', 'POST', {
        sessionId: state.session.sessionId,
        question,
        viewerEmail: viewerEmail()
      });
      state.session = await api(historyPath());
      $('question').value = '';
      renderHistory();
      notice('답변을 받았습니다. 근거와 추정 여부를 확인하세요.');
    });
  }

  // 사용자 선택 상자가 바뀌면 해당 사용자의 자료를 다시 읽는다.
  function handleUserChange() {
    return action('사용자를 불러오는 중…', () => selectMember($('user').value));
  }

  // 소유자 입력 폼의 기본 제출을 막고 직접 입력 메시지를 전송한다.
  function handleOwnerSubmit(event) {
    event.preventDefault();
    return sendOwnerMessage();
  }

  // 한글 조합 중이 아닌 일반 Enter 입력만 전송으로 처리한다.
  function handleOwnerKeydown(event) {
    if (event.key !== 'Enter') {
      return;
    }
    if (event.shiftKey) {
      return;
    }
    if (event.isComposing) {
      return;
    }
    if (event.keyCode === 229) {
      return;
    }
    event.preventDefault();
    if (state.busy) {
      return;
    }
    if (!$('owner-send').disabled) {
      $('owner-message-form').requestSubmit();
    }
  }

  // 분석 영역 버튼을 선택하면 해당 영역의 요소를 표시한다.
  function handleDomainClick(event) {
    const button = event.target.closest('[data-domain]');
    if (button) {
      state.domain = button.dataset.domain;
      renderElements();
    }
  }

  // 대화 목록에서 선택한 소유자 배치를 불러온다.
  function handleBatchChange() {
    return action('대화를 불러오는 중…', async () => {
      await loadBatch($('batch').value);
      notice('선택한 배치를 불러왔습니다.');
    });
  }

  // 사용자 생성 폼을 새 페이지 이동 없이 처리한다.
  function handleCreateSubmit(event) {
    event.preventDefault();
    return createMember();
  }

  // 이전 답변의 출처 버튼을 누르면 해당 답변의 근거를 표시한다.
  function handleEvidenceClick(event) {
    const button = event.target.closest('[data-evidence-index]');
    let message;

    if (!button) {
      return;
    }
    message = state.session?.messages?.[Number(button.dataset.evidenceIndex)];
    if (message) {
      renderEvidence(message.response);
      $('evidence').scrollIntoView({ block: 'nearest', behavior: 'smooth' });
    }
  }

  // 정보이용자 선택이 바뀌면 해당 이용자의 이력을 불러온다.
  function handleActorChange() {
    return action('정보이용자의 대화를 불러오는 중…', () => selectMember(state.memberEmail));
  }

  // 새 대화 버튼으로 클론 대화방을 생성한다.
  function handleNewSession() {
    return action('새 대화를 준비하는 중…', newSession);
  }

  // 정보이용자 화면의 대화 선택 변경 시 새 대화방을 생성한다.
  function handleViewerBatchChange() {
    return action('컨텍스트를 변경해 새 대화를 준비하는 중…', newSession);
  }

  // 정보이용자 질문 폼의 기본 제출을 막고 클론에게 전송한다.
  function handleQuestionSubmit(event) {
    event.preventDefault();
    return sendQuestion();
  }

  // 동적으로 생성되는 영역 탭과 답변 출처 버튼의 이벤트를 연결한다.
  function bindDynamicEvents() {
    if (owner) {
      $('domains').addEventListener('click', handleDomainClick);
      return;
    }
    $('chat').addEventListener('click', handleEvidenceClick);
  }

  // 화면 진입 시 카탈로그·모델 설정·사용자 목록을 불러온다.
  async function initialize() {
    await action('실험 환경을 불러오는 중…', async () => {
      const [catalog, config] = await Promise.all([api('/catalog'), api('/config')]);

      state.catalog = catalog;
      if (owner) {
        $('model-info').textContent = `생성 ${config.generation} · 분석 ${config.analysis}`;
        renderElements();
      } else {
        $('model-info').textContent = `답변 ${config.answer}`;
      }
      await loadMembers(localStorage.getItem('everme-lab-user'));
      if (!config.keyConfigured) {
        notice('OPENAI_API_KEY를 설정한 뒤 서버를 다시 시작해 주세요.', true);
      } else if (!state.memberEmail) {
        notice('새 가상 인물을 만들거나 기존 사용자를 선택하세요.');
      }
    });
  }

  // HTML 이벤트 속성에서 호출할 함수만 공개하고 내부 상태와 API 처리는 숨긴다.
  window.labUi = Object.freeze({
    handleUserChange,
    openCreateDialog,
    closeCreateDialog,
    handleCreateSubmit,
    generateDialogue,
    appendDialogue,
    analyzeDialogue,
    saveAnalysis,
    startRun,
    stopRun,
    resumeRun,
    exportResults,
    handleBatchChange,
    handleOwnerSubmit,
    handleOwnerKeydown,
    handleActorChange,
    handleNewSession,
    handleViewerBatchChange,
    handleQuestionSubmit
  });

  // 함수 공개가 끝난 뒤 동적 이벤트를 연결하고 초기 조회를 실행한다.
  bindDynamicEvents();
  initialize();
})();
