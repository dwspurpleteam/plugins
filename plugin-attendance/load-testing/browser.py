"""One Meet moderator and 29 LiveKit clients, no guest tracks."""

import json
import time
from urllib.parse import parse_qs, urlparse

from playwright.sync_api import sync_playwright

plugin = "/apps/plugin-attendance"
rooms = "/meet/api/v1/rooms"


def scenario(origin, key, client, out, count):
    with sync_playwright() as pw:
        browser = pw.chromium.launch(
            channel="chrome",
            args=[
                "--no-proxy-server",
                "--use-fake-device-for-media-stream",
                "--ignore-certificate-errors",
                "--disable-background-timer-throttling",
            ],
        )
        ctx = browser.new_context(
            ignore_https_errors=True,
            base_url=origin,
            viewport={"width": 1600, "height": 1000},
            permissions=[],
        )
        ctx.grant_permissions([], origin=origin)
        api = ctx.request
        admin = {"x-api-key": key}
        for _ in range(90):
            if api.get(rooms, headers=admin).ok and api.get(plugin + "/actuator/health").ok:
                break
            time.sleep(1)
        room = api.post(rooms, data={"roomName": "Isolated Attendance"}, headers=admin)
        assert room.status == 201, room.status
        rid = room.json()["roomId"]
        members, tokens = [], []
        for i in range(count):
            name = f"Lab{i:02}"
            r = api.post(
                f"{rooms}/{rid}/members",
                headers=admin,
                data={"name": name, "baseRole": "speaker" if i else "moderator"},
            )
            assert r.status == 201, r.status
            members.append(r.json()["memberId"])
            if i:
                token = api.post(
                    f"/meet/internal-api/v1/rooms/{rid}/members/token",
                    data={"secret": members[-1], "joinMeeting": True, "participantName": name},
                )
                assert token.ok, token.status
                tokens.append(token.json()["token"])
        print("provisioned", len(members), flush=True)
        page = ctx.new_page()
        page.on(
            "response",
            lambda r: (
                print(r.status, urlparse(r.url).path, flush=True)
                if r.status >= 400 or "plugin" in r.url
                else None
            ),
        )
        page.set_default_timeout(30000)
        page.goto(f"/meet/room/{rid}?secret=" + members[0])
        page.locator("#participant-name-submit").click()
        page.locator("#join-button").click()
        page.get_by_test_id("plugins-button").first.click()
        page.wait_for_timeout(1200)
        row = page.locator("article.plugin-row").filter(has_text="Плагин посещаемости")
        row.locator("button").last.click()
        row.locator("select").select_option("1.0.2")
        t = time.perf_counter()
        row.locator("button").last.click()
        iframe = page.locator("ov-plugin-iframe-window iframe").first
        frame = iframe.element_handle().content_frame()
        frame.locator("li.person").first.wait_for()
        activation = time.perf_counter() - t
        call = parse_qs(urlparse(iframe.get_attribute("src")).query)["callId"][0]
        assert call.startswith("RM_")
        print("activated", call, flush=True)
        # Capture first insertion of each participant in each list, including collapsed departure rows.
        frame.evaluate("""() => {
          window.seen = {};
          new MutationObserver(() => {
            for(let el of document.querySelectorAll('li.person')){
              let k=(el.matches('.gone')?'out':'in')+el.title;
              window.seen[k] ??= performance.timeOrigin+performance.now()
            }
          }).observe(document.body,{subtree:true,childList:true,attributes:true})
        }""")
        drive = ctx.new_page()
        drive.goto("/driver")
        drive.add_script_tag(path=str(client))
        guests = drive.evaluate(
            """async tokens=>{
          window.clients=tokens.map(()=>new LivekitClient.Room());
          return await Promise.all(clients.map(async(r,i)=>{
            const start=performance.timeOrigin+performance.now();
            await r.connect(location.origin.replace('https:','wss:')+'/livekit',tokens[i],{autoSubscribe:false});
            return {id:r.localParticipant.identity,start,connected:performance.timeOrigin+performance.now(),
                    tracks:r.localParticipant.trackPublications.size}
          }))
        }""",
            tokens,
        )
        assert all(g["tracks"] == 0 for g in guests)
        base = f"{plugin}/api/calls/{call}"

        def snapshot():
            result = api.get(base + "/participants").json()
            assert result["callId"] == call and not result["gaps"] and not result["persistencePending"]
            return result

        ids = {x["id"] for x in guests}
        assert len(ids) == len(tokens)
        print("connected", len(ids), flush=True)
        frame.wait_for_function(
            "n=>document.querySelectorAll('li.person:not(.gone)').length===n", arg=count
        )
        first = snapshot()
        assert {x["participantId"] for x in first["present"]} == ids | {
            first["present"][0]["participantId"]
        } and not first["left"]
        assert len(first["present"]) == count
        assert {x["participantId"] for x in first["present"]} == set(
            frame.locator("li.person").evaluate_all("a=>a.map(x=>x.title)")
        )
        page.wait_for_timeout(2200)
        exits = drive.evaluate("""async()=>await Promise.all(clients.map(async r=>{
            const t=performance.timeOrigin+performance.now();await r.disconnect();return t
        }))""")
        frame.wait_for_function(
            "n=>document.querySelectorAll('li.person.gone').length===n", arg=len(ids)
        )
        second = snapshot()
        assert len(second["present"]) == 1 and {x["participantId"] for x in second["left"]} == ids
        seen = frame.evaluate("window.seen")
        for x, t in zip(guests, exits):
            x.update(disconnect=t, joinedDOM=seen["in" + x["id"]], leftDOM=seen["out" + x["id"]])

        def save():
            (out / "browser.json").write_text(
                json.dumps(
                    dict(
                        call=call,
                        guests=guests,
                        activation=activation,
                        first=first,
                        second=second,
                        version=browser.version,
                    ),
                    indent=2,
                )
            )

        save()
        page.close()
        for _ in range(45):
            end = snapshot()
            if end["status"] == "ENDED":
                break
            time.sleep(1)
        (out / "final.json").write_text(json.dumps(end, indent=2))
        assert end["status"] == "ENDED" and not end["present"] and len(end["left"]) == count, end[
            "status"
        ]
        for fmt in ("csv", "pdf"):
            start = time.perf_counter()
            r = api.get(f"{base}/report?format={fmt}")
            assert r.ok, r.status
            (out / ("report." + fmt)).write_bytes(r.body())
            elapsed = round((time.perf_counter() - start) * 1000, 3)
            (out / (fmt + ".ms")).write_text(str(elapsed))
            print(fmt, elapsed, flush=True)
        assert (
            api.get(plugin + "/api/archive", params={"participantId": guests[0]["id"]}).json()["items"][
                0
            ]["callId"]
            == call
        )
        print("complete", flush=True)
        browser.close()
