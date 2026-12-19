/*
 * Browser-only regression for the production management assets.
 * Usage: serve assets read-only, load manage.html in a same-origin iframe,
 * then await runManageLayoutRegression(iframe). No Android API is mocked;
 * this checks CSS/DOM geometry, NOT persistence, device rotation or real IME.
 */
async function runManageLayoutRegression(frame) {
    const win = frame.contentWindow;
    const doc = win.document;
    const pause = () => new Promise(resolve => setTimeout(resolve, 100));
    const fixture = {
        enabled: true,
        items: [
            {kind: 'csp', key: 'layout-csp', site: {
                key: 'layout-csp', name: 'Long site name ' + 'X'.repeat(80), type: 3,
                api: 'https://example.test/' + 'a'.repeat(180),
                ext: 'https://example.test/ext', header: {'User-Agent': 'layout-test'}
            }},
            {kind: 'webHome', key: 'layout-web', site: {
                key: 'layout-web', name: 'WebHome ' + 'W'.repeat(80),
                homePage: 'https://example.test/' + 'h'.repeat(180),
                extensions: ['https://example.test/' + 'e'.repeat(180) + '.js']
            }},
            {kind: 'live', name: 'Live ' + 'L'.repeat(80), live: {
                name: 'Live ' + 'L'.repeat(80), url: 'https://example.test/live.m3u',
                groups: [{name: 'layout-group', channels: []}]
            }},
            {kind: 'other', other: {parses: [{name: 'P'.repeat(80), url: 'https://example.test/parse'}]}}
        ]
    };
    // Fixtures only exercise the normal renderer. Never call saveCspManage.
    win.eval(`cspRegistry=normalizeCspRegistry(${JSON.stringify(fixture)});` +
        "cspLoadedKey=activeKey();cspMode='form';renderCspManage();");
    doc.querySelector('#navCsp').click();
    const result = {scope: 'production CSS/DOM + synthetic records, no Android backend/device/real IME', cases: [], failures: []};
    function assert(condition, message) { if (!condition) result.failures.push(message); }
    function bounds(el) {
        const r = el.getBoundingClientRect();
        return {left:r.left, right:r.right, top:r.top, bottom:r.bottom, width:r.width, height:r.height};
    }
    for (const [width, height] of [[320,640],[360,780],[390,844],[412,915],[640,280],[844,390],[960,400],[1024,600],[1280,900]]) {
        frame.width = width;
        frame.height = height;
        await pause();
        win.syncManageViewport();
        const main = doc.querySelector('.manage-body');
        for (const mode of ['form', 'json']) {
            win.eval(`cspMode='${mode}';renderCspManage();`);
            doc.querySelectorAll('#viewCsp details').forEach(el => {el.open = true;});
            main.scrollTop = 0;
            main.scrollLeft = 0;
            await pause();
            const label = `${width}x${height}/${mode}`;
            const visible = [...doc.querySelectorAll('#viewCsp, #viewCsp *')].filter(el => el.getClientRects().length);
            const overflow = visible.filter(el => {
                const r = el.getBoundingClientRect();
                return r.left < -1 || r.right > width + 1;
            }).map(el => ({tag:el.tagName, cls:el.className, bounds:bounds(el)}));
            assert(overflow.length === 0, `${label}: element spills horizontally`);
            assert(main.scrollWidth <= main.clientWidth + 1, `${label}: main scrollWidth ${main.scrollWidth} > ${main.clientWidth}`);
            const view = bounds(doc.querySelector('#viewCsp'));
            assert(view.left >= 11 && view.right <= width - 11, `${label}: missing side gutters`);
            const nav = bounds(doc.querySelector('.md-nav-bar'));
            assert(nav.bottom <= height + 1, `${label}: bottom navigation outside viewport`);
            assert(bounds(main).bottom <= nav.top + 1, `${label}: scroll area overlaps navigation`);
            if (mode === 'json' && width > height && height <= 600) {
                const cardMinimum = parseFloat(win.getComputedStyle(doc.querySelector('.csp-json-card')).minHeight) || 0;
                assert(cardMinimum <= Math.max(180, main.clientHeight), `${label}: desktop minimum height applied to short landscape editor`);
            }
            main.scrollTop = main.scrollHeight;
            await pause();
            const tail = mode === 'json' ? doc.querySelector('#cspRaw') : doc.querySelector('#cspList').lastElementChild;
            assert(bounds(tail).bottom <= bounds(main).bottom + 1, `${label}: content bottom unreachable by scrolling`);
            if (mode === 'form') {
                for (const area of doc.querySelectorAll('#viewCsp .advanced-panel textarea')) {
                    const r = bounds(area), p = bounds(area.closest('.advanced-panel'));
                    assert(r.left >= p.left && r.right <= p.right, `${label}: advanced textarea outside panel`);
                }
            }
            result.cases.push({label, width, height, mode, overflow, mainClientWidth:main.clientWidth,
                mainScrollWidth:main.scrollWidth, navBottom:nav.bottom, sideGutters:[view.left,width-view.right],
                bottomReachable:bounds(tail).bottom <= bounds(main).bottom + 1});
        }
    }
    // Emulate the value written by syncManageViewport when the visual viewport
    // shrinks. This verifies CSS inheritance, not the real soft-keyboard event.
    frame.width = 844;
    frame.height = 390;
    await pause();
    const reducedHeight = 230;
    doc.documentElement.style.setProperty('--manage-viewport-height', `${reducedHeight}px`);
    await pause();
    const appHeight = doc.querySelector('#app').getBoundingClientRect().height;
    const navBottom = doc.querySelector('.md-nav-bar').getBoundingClientRect().bottom;
    assert(Math.abs(appHeight - reducedHeight) <= 1, 'root visualViewport value is shadowed');
    assert(navBottom <= reducedHeight + 1, 'navigation outside reduced viewport');
    result.simulatedViewportHeight = {requested:reducedHeight, appHeight, navBottom};
    win.syncManageViewport();
    // Resizing the same document exercises layout reflow with editing focus.
    const editor = doc.querySelector('#cspRaw');
    editor.focus();
    frame.width = 390;
    frame.height = 844;
    await pause();
    frame.width = 844;
    frame.height = 390;
    await pause();
    assert(doc.activeElement === editor, 'editing focus lost on iframe resize');
    result.focusRetainedOnIframeResize = doc.activeElement === editor;
    result.passed = result.failures.length === 0;
    return result;
}
