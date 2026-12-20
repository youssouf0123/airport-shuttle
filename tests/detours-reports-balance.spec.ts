import { expect, test } from '@playwright/test';

test('dispatcher previews detours and cannot submit an over-limit group', async ({ page }) => {
  const pickups = [1,2].map(id => ({
    id, passengerName:'Passenger '+id, pickup:{name:'Pickup'}, destination:{name:'Hotel'},
    pickupAt:new Date().toISOString(),passengers:1,bags:1
  }));
  let assignments=0;
  await page.route('**/api/**', async route => {
    const path=new URL(route.request().url()).pathname;
    if(path==='/api/shared-rides')assignments++;
    const responses:Record<string,unknown>={
      '/api/auth/me':{id:3,name:'Dispatch',role:'DISPATCHER'},
      '/api/drivers':[{id:5,name:'Test driver',onDuty:1,vehicleId:1}],
      '/api/trips/queue':{content:[],totalPages:0,totalElements:0},
      '/api/shared-rides/candidates':{content:pickups,page:0,totalPages:1,totalElements:2},
      '/api/shared-rides/preview':{allowed:false,riders:[{tripId:1,passengerName:'Passenger 1',directMinutes:10,sharedMinutes:26,extraMinutes:16}]}
    };
    await route.fulfill({json:responses[path]??[]});
  });
  await page.goto('/dispatcher/');
  await page.locator('a[routerlink="/shared-rides"]').evaluate((el:HTMLElement)=>el.click());
  await expect(page.locator('.shared-ride-item')).toHaveCount(2);
  for(const checkbox of await page.locator('.shared-ride-list input').all())await checkbox.check();
  await page.locator('select[name=driver]').selectOption({index:1});
  await page.getByRole('button',{name:'Preview travel times'}).click();
  await expect(page.locator('.detour-preview')).toContainText('+16');
  await expect(page.getByRole('button',{name:/Group and assign rides/})).toBeDisabled();
  expect(assignments).toBe(0);
});

test('passenger sees the estimated fare and can report only after pickup',async({page})=>{
  const pickup={id:1,name:'Pickup',lat:12.6,lng:-8},destination={...pickup,id:2,name:'Hotel'};
  const trip={id:42,passengerName:'Test passenger',pickup,destination,status:'ACCEPTED',rideType:'REGULAR',pickupAt:new Date().toISOString(),
    fareXof:7500,balanceXof:1500,fareCents:1250,version:1};
  let submitted=false;
  await page.route('**/api/**',async route=>{
    const path=new URL(route.request().url()).pathname;
    if(path==='/api/trips/42/reports'){
      if(route.request().method()==='POST'){expect(route.request().postDataJSON().description).toBe('Pickup gate is closed');submitted=true}
      return route.fulfill({json:route.request().method()==='POST'?{id:8}:submitted?[{id:8,description:'Pickup gate is closed'}]:[]});
    }
    const responses:Record<string,unknown>={'/api/auth/me':{id:1,name:'Test passenger',role:'PASSENGER'},'/api/trips':[trip],'/api/locations':[pickup,destination]};
    await route.fulfill({json:responses[path]??[]});
  });
  await page.goto('/passenger/?trip=42');
  await expect(page.locator('trip-detail .fare')).toHaveCount(1);
  await expect(page.locator('trip-detail .fare')).toContainText(/Estimated fare/i);
  await expect(page.locator('ride-report')).toHaveCount(0);
  trip.status='IN_TRANSIT';trip.version++;
  await page.locator('ride-report summary').click();
  await page.locator('ride-report textarea').fill('Pickup gate is closed');
  await page.getByRole('button',{name:'Send to dispatch'}).click();
  await expect(page.locator('ride-report')).toContainText('Report sent · #8');
});
