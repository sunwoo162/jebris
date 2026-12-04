(function () {
    'use strict';
    function el(tag, text) { var node = document.createElement(tag); if (text !== undefined) node.textContent = text; return node; }
    function list(parent, title, values) {
        if (!values.length) return;
        parent.appendChild(el('h4', title));
        var items = el('ul');
        values.forEach(function (value) { items.appendChild(el('li', value)); });
        parent.appendChild(items);
    }
    function approvalNote(kit) {
        return kit && kit.policy === 'D26' ? '승인은 프로젝트 자동 생성에 동의하는 결정이에요. 운영 활성화 승인 전에는 생성하지 않아요. 승인한 개발 체크리스트도 업무 하위 단계로 그대로 만들어져요.' : '';
    }
    function render(parent, kit) {
        if (!kit || kit.policy !== 'D26') return;
        var section = el('section');
        section.appendChild(el('h4', '개발 프로젝트 · ' + kit.projectName));
        section.appendChild(el('p', '부품 검색 상태: ' + kit.searchStatus + ' · 공고 규정 대조: ' + kit.ruleReview.status));
        list(section, '기능 목록', kit.features.map(function (feature) { return feature.title; }));
        kit.components.forEach(function (component) {
            section.appendChild(el('h4', component.featureId + ' · ' + component.repository + ' · ' + component.license));
            section.appendChild(el('p', '선정 이유: ' + component.reason));
            section.appendChild(el('p', '출처 표시: ' + component.attribution));
        });
        list(section, '공고 조건 대조', kit.ruleReview.notices);
        list(section, '경고 · 확인 필요', kit.warnings);
        section.appendChild(el('h4', '개발 커리큘럼 · 승인 시 업무 하위 단계로 생성'));
        kit.curriculum.forEach(function (stage) { list(section, stage.title, stage.checklist.map(function (check) { return check.text; })); });
        section.appendChild(el('p', approvalNote(kit)));
        parent.appendChild(section);
    }
    window.JebrisPlanningKit = { render: render, approvalNote: approvalNote };
}());
