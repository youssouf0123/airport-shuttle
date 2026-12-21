const {chromium,webkit,devices}=require('@playwright/test');
const assert=require('node:assert/strict');

async function run(engine,device){
 const browser=await engine.launch(engine===chromium&&process.env.CHROME_BIN?{executablePath:process.env.CHROME_BIN}:{});
 const errors=[];
 try {
  for(const [role,name,pages] of [
    ['dispatcher','dispatch',['live-map','fleet-care','control','finance','earnings','system-health','drivers','history']],
    ['driver','driver',['earnings','history','settings','help']],
    ['passenger','passenger',['settings','help']]
  ]){
   const page=await browser.newPage({...devices[device],ignoreHTTPSErrors:true,locale:'en-US'});
   if(role==='driver'){
    await page.context().grantPermissions(['geolocation']);
    await page.context().setGeolocation({latitude:12.65,longitude:-8.01});
   }
   page.setDefaultTimeout(12000);
   const root='https://127.0.0.1:'+process.env.FRONT+'/'+role+'/';
   page.on('pageerror',e=>errors.push(e.message.slice(0,110)));
   page.on('response',response=>{
    if(response.status()>=500 && response.url().includes('/api/'))
     errors.push(new URL(response.url()).pathname+' '+response.status());
   });
   await page.route('**/*',route=>route.request().url().startsWith('https://127.0.0.1:')?route.continue():route.abort());
   await page.goto(root,{waitUntil:'domcontentloaded'});
   await page.locator('[name=email]').fill(name+'@shuttle.local');
   await page.locator('[name=password]').fill(process.env.DEMO_PASSWORD);
   await page.getByRole('button',{name:'Sign in',exact:true}).click();
   for(const path of ['',...pages]){
    if(path)await page.goto(root+path,{waitUntil:'domcontentloaded'});
    await page.locator('router-outlet + *').first().waitFor({state:'attached'});
    if(role==='dispatcher'&&!path){
      if(device==='Pixel 7')await page.locator('.queue-row .offer-clock').first().waitFor();
      const mode=page.getByRole('switch',{name:'Auto-assign'});
      await mode.waitFor();
      assert.equal(await mode.isChecked(),false);
      for(const enabled of [true,false]){
        const saved=page.waitForResponse(r=>r.url().endsWith('/trips/auto-assign'));
        await mode.click();
        assert.equal((await saved).status(),200);
        await page.locator('.dispatch-mode input'+(enabled?':checked':':not(:checked)')+':enabled').waitFor();
      }
    }
    if(role==='passenger'&&!path){
      const pickupTime=page.locator('input[name=pickupAt]');
      const nowButton=page.locator('.pickup-time button');
      assert.equal(await nowButton.getAttribute('aria-pressed'),'true');
      await pickupTime.fill('2030-05-10T12:30');
      assert.equal(await nowButton.getAttribute('aria-pressed'),'false');
      await nowButton.click();
      assert.equal(await pickupTime.evaluate(el=>Math.abs(Date.parse(el.value)-Date.now())<70000),true);
      const button=page.locator('form.booking-form ion-button[type=submit]');
      await button.click();
      const dialog=page.getByRole('dialog',{name:'How would you like to pay?'});
      await dialog.waitFor();
      assert.equal(await dialog.getByRole('radio',{name:'Cash'}).isChecked(),true);
      assert.equal(await dialog.getByRole('radio',{name:/Orange Money/}).isDisabled(),true);
      assert.equal(await dialog.evaluate(el=>el.scrollWidth<=el.clientWidth+1),true);
      await dialog.getByRole('button',{name:'Cancel'}).click();
      await button.click();
      await dialog.getByRole('button',{name:'Confirm cash'}).click();
      await dialog.waitFor({state:'hidden'});
      await page.getByText(/Pay the driver before departure/).waitFor();
    }
    if(role==='driver'&&!path){
      const duty=page.locator('driver-availability');
      const change=async name=>{
       await duty.getByRole('button',{name,exact:true}).click();
       await duty.locator('button[aria-pressed=true]').filter({hasText:name}).waitFor();
      };
      await change('On break');
      await change('Offline');
      await page.goto(root+'settings',{waitUntil:'domcontentloaded'});
      const toggle=page.getByRole('switch',{name:'Location Sharing'});
      await toggle.click();
      await page.locator('#location-toggle[aria-checked=false]').waitFor();
      await page.goto(root,{waitUntil:'domcontentloaded'});
      await duty.getByRole('button',{name:'Online',exact:true}).click();
      await page.getByRole('button',{name:'Go to Settings'}).click();
      await toggle.click();
      await page.locator('#location-toggle[aria-checked=true]').waitFor();
      // Simulate a denied prompt without changing device permissions.
      await page.evaluate(()=>Object.defineProperty(navigator.geolocation,'getCurrentPosition',{
       configurable:true,value:(_success,deny)=>deny({code:1})
      }));
      await duty.getByRole('button',{name:'Online',exact:true}).click();
      await duty.getByText(/Allow Location in your browser/).waitFor();
      await duty.locator('button[aria-pressed=true]').filter({hasText:'Offline'}).waitFor();
      await page.evaluate(()=>{delete navigator.geolocation.getCurrentPosition});
      await change('Online');
      await duty.getByText('Location sharing active').waitFor();
      if(!await toggle.isDisabled())throw Error('Online driver can disable consent');
      await change('On break');
      await duty.getByText('Location sharing active').waitFor({state:'hidden'});
      await change('Online');
      if(device==='Pixel 7'){
       await page.goto(root,{waitUntil:'domcontentloaded'});
       await page.locator('.driver-toolbar input[type=checkbox]').check();
       const timer=page.locator('.selected-trip [role=timer]');
       await timer.waitFor();
       const previous=await timer.innerText();
       await page.waitForFunction(text=>document.querySelector('.selected-trip [role=timer]')?.innerText!==text,previous,{timeout:4000});
       const action=name=>page.getByRole('button',{name,exact:true});
       await action('Accept route').click();
       await page.locator('ride-actions').getByRole('button',{name:'SOS',exact:true}).click();
       await page.locator('ride-actions dialog[open]').getByText('Cancel').click();
       const open=async(role,name)=>{
        const tab=await browser.newPage({...devices[device],ignoreHTTPSErrors:true,locale:'en-US'});
        tab.setDefaultTimeout(12000);
        tab.on('pageerror',e=>errors.push(e.message.slice(0,110)));
        await tab.route('**/*',route=>route.request().url().startsWith('https://127.0.0.1:')?route.continue():route.abort());
        await tab.goto(new URL('/'+role+'/',root).href,{waitUntil:'domcontentloaded'});
        await tab.locator('[name=email]').fill(name+'@shuttle.local');
        await tab.locator('[name=password]').fill(process.env.DEMO_PASSWORD);
        await tab.getByRole('button',{name:'Sign in',exact:true}).click();
        await tab.locator('router-outlet + *').first().waitFor({state:'attached'});
        return tab;
       };
       const rider=await open('passenger','passenger');
       const office=await open('dispatcher','dispatch');
       await rider.locator('ion-segment-button[value=live]').click();
       await rider.locator(".trip-row:has([data-status=ACCEPTED])").first().click();
       const controls=rider.locator('ride-actions');
       await controls.getByText('Share My Ride',{exact:true}).first().click();
       await controls.getByText('Create tracking link').click();
       const hash=new URL(await controls.locator('input[readonly]').inputValue()).hash;
       const guest=await browser.newPage({...devices[device],ignoreHTTPSErrors:true,locale:'en-US'});
       guest.setDefaultTimeout(13000);
       await guest.route('**/*',route=>route.request().url().startsWith('https://127.0.0.1:')?route.continue():route.abort());
       await guest.goto(new URL('/passenger/'+hash,root).href,{waitUntil:'domcontentloaded'});
       await guest.locator('.person').waitFor();
       await controls.getByText('Revoke all my links').click();
       await controls.getByText('Create tracking link').waitFor();
       await controls.getByRole('button',{name:'Close',exact:true}).click();
       await controls.getByRole('button',{name:'SOS',exact:true}).click();
       await controls.getByText('SOS recorded',{exact:false}).waitFor();
       await office.getByRole('button',{name:'Acknowledge'}).click();
       await office.getByRole('button',{name:'Resolve'}).click();
       await office.locator('incident-alerts').getByText('Yes',{exact:true}).click();
       await office.locator('incident-alerts article').waitFor({state:'hidden'});
       await guest.getByText('This link is no longer active.').waitFor();
       await Promise.all([guest.close(),office.close(),rider.close()]);
       console.log('Private tracking, revocation, SOS countdown, dispatch acknowledgment and resolution passed');
       for(const name of ['Start driving to pickup','Mark arriving','Start boarding'])await action(name).click();
       const cash=action('Confirm cash received');
       await cash.waitFor();
       assert.equal(await action('Start journey').count(),0);
       await cash.click();
       const modal=page.locator('dialog.cash-confirm');
       await modal.getByRole('button',{name:'No'}).click();
       await cash.click();
       await modal.getByRole('button',{name:'Yes'}).click();
       await action('Start journey').click();
       await action('Complete trip').click();
       await action('Complete trip').waitFor({state:'hidden'});
      }
    }
    if(path==='live-map'){
      const map=page.locator('fleet-map');
      await map.locator('.leaflet-overlay-pane path').first().waitFor();
      if(device==='Pixel 7')await map.getByRole('button',{name:/^Sam Rivera/}).click();
      await map.getByRole('button',{name:'Fit all'}).click();
    }
    if(path==='drivers'){
      const fleet=page.locator('fleet-management');
      const license=fleet.locator('[name=driverLicense]');
      await license.setInputFiles({name:'license.pdf',mimeType:'application/pdf',buffer:Buffer.from('%PDF-fixture')});
      const expiry=fleet.locator('[name=licenseExpires]');
      await expiry.fill('2030-05-10');
      assert.equal(await expiry.inputValue(),'2030-05-10');
      await fleet.locator('details.fleet-accordion:not([open]) summary').first().click();
      await fleet.getByRole('button',{name:/Add or renew insurance/}).click();
      await fleet.locator('.policy input[type=date]').fill('2030-06-01');
      assert.equal(await fleet.locator('.policy input[type=file]').count(),1);
    }
    if(path==='fleet-care'){
      const care=page.locator('fleet-care');
      await care.getByRole('button',{name:'Record service'}).click();
      await care.locator('.pick').first().click();
      await care.locator('input[name=km]').fill('16000');
      await care.locator('input[name=nextKm]').fill('16200');
      await care.locator('input[name=notes]').fill('New filter '+device);
      await care.locator('input[name=cost]').fill('1500');
      await care.getByRole('button',{name:'Save service'}).click();
      await care.getByText('New filter '+device,{exact:false}).first().waitFor();
      await care.getByRole('button',{name:'Documents & licenses'}).click();
      await care.getByText('Insurance',{exact:true}).waitFor();
      await care.getByLabel('Expiration date').fill(device==='Pixel 7'?'2024-01-01':'2024-01-02');
      await care.getByRole('button',{name:'Save',exact:true}).click();
      await care.getByText('Expiration date saved.').waitFor();
      await care.getByText('Expired',{exact:true}).waitFor();
    }
    // The first device completed a paid trip. Verify its dispatcher receipt on the second.
    if(device==='iPhone 13'&&role==='dispatcher'&&path==='history'){
      const history=page.locator('dispatcher-history');
      await history.locator('.history-row').first().waitFor();
      assert.equal(await history.locator('passenger-receipt').count(),0);
      await history.getByRole('button',{name:'Passenger history'}).click();
      await history.getByRole('button',{name:'View receipt'}).click();
      const receipt=history.getByRole('dialog',{name:'Trip receipt'});
      await receipt.getByText('Total fare').waitFor();
      await receipt.getByText(/PAYMENT.*CONFIRMED/).waitFor();
      assert.equal(await receipt.evaluate(el=>el.scrollWidth<=el.clientWidth+1),true);
      const pdf=page.waitForResponse(r=>r.url().includes('/receipt?language='));
      await receipt.getByRole('button',{name:'Download receipt'}).click();
      assert.equal((await pdf).headers()['content-type'],'application/pdf');
      await receipt.getByRole('button',{name:'Close receipt'}).click();
    }
    if(path==='settings'&&role!=='dispatcher'){
      const contacts=page.locator('safety-contacts');
      await contacts.locator('summary').click();
      if(device==='iPhone 13')assert.equal(await contacts.getByLabel('Phone',{exact:true}).first().inputValue(),'+22370000000');
      await contacts.getByText('Add contact').click();
      await contacts.getByLabel('Name',{exact:true}).last().fill('Fixture');
      await contacts.getByLabel('Phone',{exact:true}).last().fill(device==='Pixel 7'?'70000000':'70000001');
      await contacts.getByText('Save contacts').click();
      await contacts.getByText('Contacts saved').waitFor();
    }
    if(path==='finance')await page.getByText('Ride reconciliation').waitFor();
    if(path==='control')await page.locator('dispatch-control select').first().waitFor();
    if(path==='system-health')await page.locator('system-health progress').first().waitFor();
    await page.waitForTimeout(300);
    const width=await page.evaluate(()=>[document.documentElement.scrollWidth,innerWidth]);
    if(width[0]>width[1]+1)errors.push(role+'/'+path+' overflow '+width.join('/'));
   }
   console.log(device,role,'checked home and',pages.join(', '));
   await page.close();
  }
  assert.deepEqual(errors,[]);
 }finally{await browser.close()}
}
(async()=>{
 await run(chromium,'Pixel 7');
 await run(webkit,'iPhone 13');
})().catch(e=>{console.error(e);process.exitCode=1});
