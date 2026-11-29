// Single source of truth for the lab's 140 dimensions. No database connection.
const fs = require('node:fs'), path = require('node:path');
const root = path.resolve(__dirname, '../..'), out = path.join(root, 'src/main/resources/clone-lab');
const examples = require('./element-examples.cjs');
const updatePolicies = require('./update-policies.cjs');
const domains = [
    ['emotion', '정서·자극 반응', '상황을 접했을 때의 감정·감각 반응', '선택 과정·실행 습관·표현 방식', [
        ['uncertainty_anxiety', '불확실한 상황에서의 불안'], ['threat_fear', '위협·위험에 대한 두려움'], ['blocked_frustration', '목표가 막혔을 때의 좌절 반응'], ['injustice_anger', '부당한 대우에 대한 분노 반응'], ['loss_sadness', '상실 상황에서의 슬픔 반응'], ['positive_joy', '긍정적 사건에 대한 기쁨 반응'], ['anticipation', '결과를 기다릴 때의 기대·흥분'], ['public_embarrassment', '공개적인 실수에 대한 당혹감'], ['evaluation_sensitivity', '타인의 평가에 대한 정서적 민감성'], ['emotional_contagion', '타인의 감정에 영향받는 정도'], ['emotion_duration', '감정의 지속 시간'], ['mood_amplitude', '감정 변화의 폭'], ['recovery_speed', '스트레스 후 회복 속도'], ['monotony_boredom', '반복되는 단조로움에 대한 지루함'], ['novelty_stimulation', '낯선 경험에서의 자극 추구'], ['noise_sensitivity', '소음에 대한 민감성'], ['visual_sensitivity', '빛·시각적 복잡성에 대한 민감성'], ['smell_sensitivity', '냄새에 대한 민감성'], ['touch_sensitivity', '신체 접촉·촉감에 대한 민감성'], ['crowding_overload', '군중·밀집 환경에서의 과부하']]],
    ['values', '가치관', '어떤 원칙과 삶의 목표를 중요하게 여기는지', '좋아하는 대상·실제 실천 빈도', [
        ['autonomy', '자율성'], ['security', '안전·안정'], ['achievement', '성취'], ['fairness', '공정'], ['care', '타인 배려'], ['family', '가족 유대'], ['financial_comfort', '경제적 여유'], ['growth', '학습·성장'], ['tradition', '전통'], ['contribution', '사회적 기여'], ['honesty', '정직'], ['loyalty', '충성·의리'], ['privacy', '사생활'], ['health', '건강'], ['pleasure', '즐거움'], ['creativity', '창의성'], ['expertise', '전문성'], ['recognition', '사회적 인정'], ['environment', '환경 보전'], ['spirituality', '종교·영성']]],
    ['interests', '관심·선호', '특정 대상·활동에 대한 호불호', '가치의 중요도·실제 실행 빈도', [
        ['technology', '기술·디지털'], ['science', '과학'], ['history', '역사'], ['philosophy', '철학'], ['society', '사회·정치'], ['finance', '경제·투자'], ['literature', '문학'], ['visual_art', '시각예술'], ['music', '음악'], ['film_performance', '영화·공연'], ['gaming', '게임'], ['sports', '운동·스포츠'], ['travel', '여행'], ['outdoors', '자연·야외활동'], ['cooking_food', '요리·음식'], ['fashion', '패션·미용'], ['craft', '만들기·수공예'], ['animals', '동물·반려생활'], ['social_gatherings', '사교 모임'], ['collecting', '수집']]],
    ['decision', '의사결정 방식', '선택하기 전 정보를 처리하고 대안을 고르는 방식', '선택 후 실제 이행·감정 강도', [
        ['research_depth', '정보 탐색의 깊이'], ['source_verification', '근거 출처 검증'], ['alternative_breadth', '대안 비교의 폭'], ['quantitative_reasoning', '수량·통계 활용'], ['intuition', '직관 활용'], ['consultation', '타인 의견 참고'], ['deliberation_time', '결정 전 숙고 시간'], ['risk_taking', '위험 감수'], ['loss_aversion', '손실 회피'], ['long_term', '장기 결과 고려'], ['reversibility', '되돌릴 수 있는 선택 선호'], ['small_experiments', '작은 실험 후 결정'], ['explicit_criteria', '결정 기준의 사전 명시'], ['context_adaptation', '상황에 따른 기준 조정'], ['belief_revision', '새 근거에 따른 결정 수정'], ['satisficing', '충분한 대안에서 탐색 종료'], ['default_retention', '기본 선택지 유지'], ['opportunity_cost', '기회비용 고려'], ['tradeoffs', '여러 목표 간 절충'], ['contingency', '최악의 상황 대비']]],
    ['habits', '생활·실행 습관', '구체적으로 반복해서 실행한 행동', '희망·계획·선호만으로 추정한 행동', [
        ['wake_regularity', '기상 시각 규칙성'], ['sleep_regularity', '취침 시각 규칙성'], ['meal_regularity', '식사 시각 규칙성'], ['exercise', '운동 실천'], ['health_checks', '건강 상태 점검'], ['plan_recording', '계획 기록'], ['plan_execution', '계획 이행'], ['deadline', '마감 준수'], ['punctuality', '약속 시간 준수'], ['physical_order', '물리적 정리'], ['digital_order', '디지털 자료 정리'], ['expense_tracking', '지출 기록'], ['budget_adherence', '예산 준수'], ['saving', '저축 실행'], ['learning', '꾸준한 학습'], ['reading', '독서 실행'], ['procrastination', '할 일 미루기'], ['multitasking', '동시 작업'], ['rest', '휴식 확보'], ['review', '완료 후 검토']]],
    ['relations', '대인관계 방식', '관계를 형성·조율·유지할 때의 행동 경향', '단순 감정 반응·문장 형식', [
        ['social_orientation', '사회적 교류 지향'], ['stranger_approach', '낯선 사람에게 먼저 접근'], ['contact_initiation', '관계 유지 연락 주도'], ['self_disclosure', '개인적 정보 공개'], ['intimacy_speed', '친밀감 형성 속도'], ['personal_space', '관계에서 필요한 개인 공간'], ['respect_boundaries', '상대의 경계 존중'], ['assert_boundaries', '자신의 경계 명시'], ['ask_help', '도움 요청'], ['give_help', '도움 제공'], ['role_coordination', '협업 역할 조율'], ['leadership', '집단에서의 주도권 행사'], ['trust_speed', '타인 신뢰 형성 속도'], ['conflict_facing', '갈등 상황 직접 대면'], ['compromise', '갈등에서 타협안 탐색'], ['assert_position', '갈등에서 자기 입장 관철'], ['apology', '잘못 인정·사과'], ['repair', '관계 회복 시도'], ['perspective_check', '상대 관점 확인'], ['reciprocity', '관계의 상호성 기대']]],
    ['expression', '언어·표현 방식', '사용자 원문의 발화·서술 형식', 'AI 답변의 말투·내용의 가치관·실제 행동', [
        ['formality', '격식'], ['directness', '직설성'], ['certainty', '단정성'], ['sentence_length', '문장 길이'], ['detail', '설명 상세도'], ['point_first', '핵심 선제시'], ['examples', '예시 사용'], ['metaphors', '비유 사용'], ['humor', '유머 사용'], ['irony', '반어·풍자 사용'], ['emotion_words', '감정어 사용'], ['emphasis', '강조 표현'], ['hedging', '완곡 표현'], ['questions', '질문 사용'], ['clarification', '되묻기·요약 확인'], ['terminology', '전문용어 사용'], ['slang', '구어·속어 사용'], ['emoji', '이모지 사용'], ['structure', '목록·구조화 사용'], ['personal_examples', '개인 경험 인용']]]
];
const boundaries = { emotion_duration: '발생 강도가 아니라 감정이 남는 시간. recovery_speed는 스트레스 후 기능 회복 속도.', recovery_speed: '높을수록 빠른 회복. 감정 자체의 지속 시간과 구별.', evaluation_sensitivity: '평가로 생긴 감정만 측정. 사회적 인정을 중요시하는 가치와 구별.', novelty_stimulation: '낯선 자극의 강도를 찾는 반응. 위험을 감수하는 선택과 구별.', risk_taking: '불확실한 이익을 위한 선택. 이미 소유한 것의 상실 반응은 loss_aversion.', loss_aversion: '이미 소유한 자원의 손실 회피. 불확실한 이익 선택은 risk_taking.', source_verification: '정보 출처의 신뢰성을 확인하는가. 탐색량 자체는 research_depth.', context_adaptation: '상황 변화에 기준을 조정. 새 증거로 믿음 수정은 belief_revision.', satisficing: '높을수록 충분한 안에서 멈춤. 낮을수록 최선 탐색을 계속.', sentence_length: '한 문장의 길이만 측정. 설명 전체 정보량은 detail.', detail: '전체 설명의 정보량. 한 문장 길이와 구별.', directness: '요구·의도의 직접 전달. 표현을 사실로 확신하는 정도는 certainty.', hedging: '상대 부담을 줄이는 완곡한 표현. 사실 불확실성은 certainty.', clarification: '상대 의미를 확인하는 되묻기. 일반 질문 사용과 구별.', conflict_facing: '갈등을 직접 다루는가. 합의나 입장 관철과 독립.', social_orientation: '0=내향, 50=중간, 100=외향. 사교 활동의 호불호와 실제 접근 행동은 별도.', saving: '실제 저축 행동. 경제적 여유 가치·투자 관심과 구별.' };
const catalog = {
    version: 'lab-140-v1', updatePolicyVersion: updatePolicies.version, domains: domains.map(([code, label, definition, exclude, items]) => ({
        code, label, definition, exclude, table: 'profile_' + code, elements: items.map(([key, name], index) => {
            const anchors = code === 'interests' ? ['강한 기피', '기피', '중립', '선호', '강한 선호'] : code === 'values' ? ['거의 중요하지 않음', '낮은 중요도', '중간 중요도', '높은 중요도', '최우선 가치'] : key === 'social_orientation' ? ['매우 내향적', '내향적', '중간·상황에 따라 다름', '외향적', '매우 외향적'] : ['매우 낮음·거의 없음', '낮음', '중간', '높음', '매우 높음'];
            if (code === 'habits') anchors.splice(0, 5, '거의 하지 않음·불규칙', '드물게 실천', '때때로 실천·중간 규칙성', '자주 실천', '거의 항상 실천·규칙적');
            if (['emotion_duration', 'deliberation_time', 'sentence_length'].includes(key)) anchors.splice(0, 5, '매우 짧음', '짧음', '중간', '김', '매우 김');
            if (['recovery_speed', 'intimacy_speed', 'trust_speed'].includes(key)) anchors.splice(0, 5, '매우 느림', '느림', '중간', '빠름', '매우 빠름');
            if (key === 'formality') anchors.splice(0, 5, '매우 비격식', '비격식', '중간·상황에 따라 다름', '격식', '매우 격식');
            if (key === 'directness') anchors.splice(0, 5, '매우 간접적', '간접적', '중간', '직접적', '매우 직접적');
            if (key === 'certainty') anchors.splice(0, 5, '매우 유보적', '유보적', '중간', '단정적', '매우 단정적');
            const positiveExample = examples[code]?.[index] || (code === 'interests' ? `나는 ${name}을 정말 좋아해요.` : `나에게 ${name}은 다른 조건을 포기할 만큼 중요해요.`);
            const updatePolicy = updatePolicies.policies.get(code + '.' + key);
            if (!updatePolicy) throw Error('Missing update policy: '+code+'.'+key);
            return { updatePolicy, code: code + '.' + key, column: key, label: name, definition: `${name}: ${definition} 중 이 요소에 해당하는 정도만 측정한다.`, exclude, boundary: boundaries[key] || `${name}에 직접 해당하는 근거만 사용한다. ${exclude}는 이 점수로 대신 측정하지 않는다.`, anchors: Object.fromEntries([0, 25, 50, 75, 100].map((n, i) => [n, anchors[i]])), positiveExample, counterExample: code === 'habits' ? `${name}을 앞으로 하고 싶다는 희망만으로 실천 점수를 올리지 않는다.` : code === 'expression' ? `AI가 ${name}의 말투로 답한 것을 사용자 근거로 삼지 않는다.` : `주제에 ${name}이 등장했다는 이유만으로 사용자 특성을 단정하지 않는다.` };
        })
    }))
};
if (catalog.domains.flatMap(d=>d.elements).length !== updatePolicies.policies.size) throw Error('Policy/catalog mismatch');
fs.mkdirSync(out, { recursive: true }); fs.writeFileSync(path.join(out, 'catalog.json'), JSON.stringify(catalog, null, 2) + '\n');
// DDL/DBML은 clone-lab-design.dbml과 검토된 schema.sql에서 별도 관리한다.
let md = '# 140개 요소 명세\n\n0~100 독립 점수. 50은 중간, NULL은 근거 부족이다. 정책 버전: element-cap-v1. 상한 10·20·40은 실험용 반영 속도이며 심리학적 신뢰도가 아니다. 아래 사례는 판단 지침이며 문장 하나만으로 극단 점수를 확정하는 규칙이 아니다.\n';
for (const d of catalog.domains) { md += `\n## ${d.label}\n\n${d.definition}. 제외: ${d.exclude}.\n`; for (const e of d.elements) md += `\n### ${e.code} — ${e.label}\n\n${e.definition}\n\n- 기준: ${Object.entries(e.anchors).map(([n, t]) => `${n}=${t}`).join(' / ')}\n- 반영 정책: 상한 ${e.updatePolicy.maxWeight} / ${e.updatePolicy.rationale}\n- 경계: ${e.boundary}\n- 근거 예: ${e.positiveExample}\n- 오판 예: ${e.counterExample}\n`; }
const docs = path.join(root, 'clone-lab/docs');
fs.mkdirSync(docs, { recursive: true });
fs.writeFileSync(path.join(docs, 'ELEMENTS.md'), md);
console.log('Generated 140 elements / 7 profile tables / 11 total tables');
