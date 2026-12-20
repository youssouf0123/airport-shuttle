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
    }
    if(path==='live-map'){
      const map=page.locator('fleet-map');
      await map.locator('.leaflet-overlay-pane path').first().waitFor();
      if(device==='Pixel 7')await map.getByRole('button',{name:/^Sam Rivera/}).click();
      await map.getByRole('button',{name:'Fit all'}).click();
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
