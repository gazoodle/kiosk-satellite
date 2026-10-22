"""Touch on the Overview screenshot plays taps, holds and drags on the kiosk."""
import json
import struct
import zlib
from functools import partial
from http.server import SimpleHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from threading import Thread
from playwright.sync_api import sync_playwright, expect

APP = Path(__file__).resolve().parents[1]
ROOT = APP / 'remote-ui'
english = {k: v for p in (APP / 'l10n/source').glob('*.arb') for k, v in json.loads(p.read_text()).items() if not k.startswith('@')}
settings = [dict(key='ui.language', value='en')]


def png(width, height):
    def chunk(kind, data):
        return struct.pack('>I', len(data)) + kind + data + struct.pack('>I', zlib.crc32(kind + data))
    rows = b''.join(b'\x00' + b'\x80' * width * 3 for _ in range(height))
    return (b'\x89PNG\r\n\x1a\n' + chunk(b'IHDR', struct.pack('>IIBBBBB', width, height, 8, 2, 0, 0, 0))
            + chunk(b'IDAT', zlib.compress(rows)) + chunk(b'IEND', b''))


# A landscape panel, drawn at its own size in the frame.
shot = png(400, 250)
touches = []
shots = []
refusal = [None]


def api(route):
    path = route.request.url.split('/api/', 1)[1]
    if path == 'screenshot':
        shots.append(path)
        return route.fulfill(body=shot, content_type='image/png')
    name = path.removeprefix('commands/')
    if name == 'touchScreen':
        touches.append(route.request.post_data_json['points'])
        if refusal[0]:
            return route.fulfill(json=dict(ok=False, error=refusal[0]))
    route.fulfill(json=dict(ok=True, data={}))


class Handler(SimpleHTTPRequestHandler):
    def log_message(self, *_): pass


server = ThreadingHTTPServer(('127.0.0.1', 0), partial(Handler, directory=str(ROOT)))
Thread(target=server.serve_forever, daemon=True).start()
base = f'http://127.0.0.1:{server.server_port}'
try:
    with sync_playwright() as p:
        browser = p.chromium.launch(headless=True, args=['--no-sandbox'])
        page = browser.new_page(viewport=dict(width=1200, height=1400))
        errors = []
        page.on('pageerror', lambda e: errors.append(str(e)))
        html = (ROOT / 'index.html').read_text().replace('<script type="module" src="static/main.js?v=__KSV__"></script>', '')
        page.route(base + '/', lambda r: r.fulfill(body=html, content_type='text/html'))
        page.route('**/static/catalogs.js', lambda r: r.fulfill(body='export const catalogs = ' + json.dumps({'en': english}) + ';', content_type='text/javascript'))
        page.route('**/api/**', api)
        page.goto(base + '/')
        page.evaluate("localStorage.clear()")
        page.evaluate("async s=>{const c=await import('/static/core.js');c.showView('app');c.cacheSettings(s);(await import('/static/tabs.js')).showTab('dashboard',{refresh:false});await(await import('/static/overview.js')).initOverview();await(await import('/static/panels.js')).loadScreenshot();}", settings)
        img = page.locator('#shotWrap img')
        expect(img).to_be_visible()
        button = page.locator('#shotTouch')
        expect(button).to_have_attribute('aria-label', 'Touch the screen')
        expect(button).to_have_attribute('aria-pressed', 'false')

        # Off: a click on the picture is only a click on the picture.
        box = img.bounding_box()
        page.mouse.click(box['x'] + 100, box['y'] + 50)
        page.wait_for_timeout(200)
        assert touches == [], touches

        button.click()
        expect(button).to_have_attribute('aria-pressed', 'true')
        expect(page.locator('#shotTaken')).to_have_text('Click, hold or drag the picture to touch the screen')
        assert page.evaluate("localStorage.getItem('ks_shot_touch')") == '1'
        box = img.bounding_box()
        assert round(box['width']) == 400, box

        # A tap: a press and a lift in the same place, a quarter across and
        # a fifth down, as fractions of the kiosk's screen.
        before = len(shots)
        page.mouse.click(box['x'] + 100, box['y'] + 50)
        page.wait_for_timeout(300)
        tap = touches.pop()
        assert len(tap) == 2 and tap[0][:2] == tap[1][:2] == [0.25, 0.2] and tap[0][2] == 0, tap
        # The picture is taken again while the kiosk answers.
        page.wait_for_timeout(1600)
        assert len(shots) - before == 2, shots

        # A hold keeps the finger down for as long as the mouse was.
        page.mouse.move(box['x'] + 200, box['y'] + 125)
        page.mouse.down()
        page.wait_for_timeout(700)
        page.mouse.up()
        page.wait_for_timeout(200)
        hold = touches.pop()
        assert len(hold) == 2 and hold[1][:2] == [0.5, 0.5] and hold[1][2] >= 650, hold

        # A drag: a press, the moves at their times and the lift, outside
        # the picture clamped to its edge.
        page.mouse.move(box['x'] + 200, box['y'] + 200)
        page.mouse.down()
        for step in range(1, 9):
            page.wait_for_timeout(25)
            page.mouse.move(box['x'] + 200, box['y'] + 200 - step * 30)
        page.mouse.up()
        page.wait_for_timeout(200)
        drag = touches.pop()
        assert drag[0][:2] == [0.5, 0.8] and drag[-1][:2] == [0.5, 0.0], drag
        assert len(drag) > 4, drag
        times = [p[2] for p in drag]
        assert times == sorted(times) and times[0] == 0, times
        assert all(0 <= p[0] <= 1 and 0 <= p[1] <= 1 for p in drag), drag

        # A right click is not a touch.
        page.mouse.click(box['x'] + 100, box['y'] + 50, button='right')
        page.wait_for_timeout(200)
        assert touches == [], touches

        # The letterbox around a picture squeezed into its box is not the
        # screen; the picture inside it is.
        img.evaluate("el => { el.style.width = '800px'; el.style.height = '250px'; el.style.maxWidth = 'none'; el.style.objectFit = 'contain'; }")
        box = img.bounding_box()
        page.mouse.click(box['x'] + 50, box['y'] + 125)
        page.wait_for_timeout(200)
        assert touches == [], touches
        page.mouse.click(box['x'] + 400, box['y'] + 125)
        page.wait_for_timeout(200)
        assert touches.pop()[0][:2] == [0.5, 0.5]
        img.evaluate("el => el.removeAttribute('style')")
        box = img.bounding_box()

        # A refusal from the kiosk says why.
        refusal[0] = 'Turn the screen on to touch it.'
        page.mouse.click(box['x'] + 100, box['y'] + 50)
        expect(page.locator('.toast')).to_contain_text('Turn the screen on to touch it.')
        touches.clear()
        refusal[0] = None

        # Off again: the picture stops taking touches and the label returns.
        button.click()
        expect(button).to_have_attribute('aria-pressed', 'false')
        expect(page.locator('#shotTaken')).not_to_have_text('Click, hold or drag the picture to touch the screen')
        page.mouse.click(box['x'] + 100, box['y'] + 50)
        page.wait_for_timeout(200)
        assert touches == [], touches
        assert not errors, errors
        browser.close()
finally:
    server.shutdown()
print('Overview touch browser checks passed')
