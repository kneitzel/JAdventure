// JADV-37 JADV-38 JADV-39 JADV-40 JADV-42 · P18–P20
// Use the locally installed test browser against an isolated account server.
const { chromium } = require('playwright');
const assert = require('node:assert/strict');

async function check() {
    const browser = await chromium.launch({headless:true});
    try {
        const url = 'http://127.0.0.1:' + process.env.JADV_TEST_WEB;
        async function login(name, password) {
            const page = await browser.newPage();
            page.setDefaultTimeout(5000);
            await page.goto(url);
            await page.fill('input[name=login]',name);
            await page.fill('input[name=password]',password);
            await page.getByText('Anmelden',{exact:true}).filter({visible:true}).last().click();
            await page.getByText('Abmelden').waitFor();
            return page;
        }
        const admin = await login('admin',process.env.JADV_TEST_ADMIN);
        await admin.getByText('Benutzerverwaltung').click();
        async function saveWizard(row,enabled) {
            await row.getByLabel('Magier').setChecked(enabled);
            const [response] = await Promise.all([
                admin.waitForResponse(r=>r.request().method()==='POST' && new URL(r.url()).pathname==='/admin/flags'),
                row.getByText('Speichern').click()
            ]);
            assert.equal(response.status(),303);
            await admin.goto(url+'/admin');
            assert.equal(await row.getByLabel('Magier').isChecked(),enabled);
        }
        if (process.argv[2] === 'wizard') {
            const fs = require('node:fs');
            const player = admin.locator('article').filter({hasText:'Camera'});
            for (const action of ['grant','revoke']) {
                const end = Date.now()+45000;
                while (!fs.existsSync(process.env.JADV_TEST_SYNC+'/'+action)) {
                    if (Date.now()>end) throw Error('timeout');
                    await new Promise(resolve=>setTimeout(resolve,100));
                }
                await saveWizard(player,action==='grant');
            }
            return;
        }
        const account = admin.locator('article').filter({hasText:'Robin'});
        await account.getByText('Falk5 · Mensch',{exact:true}).waitFor();
        assert.equal(await account.getByText('Luna1 · Mensch').count(),0);
        await admin.locator('article').filter({hasText:'Mira'}).getByText('Luna1 · Mensch').waitFor();
        assert.equal(await admin.getByText('Abschied · Mensch').count(),0);
        if (process.argv[2] === 'end') {
            await account.getByText('Sitzung beenden',{exact:true}).click();
            await account.getByText('Keine aktiven Sitzungen').waitFor();
            await saveWizard(account,true);
            const wizard = await login('Robin',process.env.JADV_TEST_ROBIN);
            assert.equal(await wizard.locator('a[href="/admin"]').count(),0);
            const response = await wizard.goto(url+'/admin');
            assert.equal(response.status(),403);
        } else {
            await admin.getByText('Registrierung schließen',{exact:true}).click();
            await admin.getByText('Registrierung geschlossen',{exact:true}).waitFor();
            await account.getByLabel('Aktiv').uncheck();
            await account.getByText('Speichern').click();
            await account.getByText('Keine aktiven Sitzungen').waitFor();
        }
    } finally {
        await browser.close();
    }
}

check().catch(error => { console.error(error.name, 'browser check failed at',process.argv[2]); process.exitCode = 1; });
