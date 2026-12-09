import {expect,test} from '@playwright/test';

test('dispatcher refund uses the confirmed payment receipt',async({page})=>{
  const place={id:1,name:'Station',lat:12.6,lng:-8};
  const trip={id:42,passengerName:'Passenger',pickup:place,destination:place,status:'COMPLETED',fareCents:1000,fareXof:6000,pickupAt:new Date().toISOString(),version:1};
  const payments=[{id:11,provider:'WAVE',kind:'PAYMENT',reference:'W-42',status:'CONFIRMED',amountXof:5000}];
  await page.route('**/api/**',async route=>{
    const path=new URL(route.request().url()).pathname;
    const responses:Record<string,unknown>={'/api/auth/me':{id:4,name:'Dispatch',role:'DISPATCHER'},'/api/trips/queue':{content:[trip],totalPages:1,totalElements:1},'/api/locations':[place],'/api/trips/42/transactions':payments};
    await route.fulfill({json:responses[path]??[]});
  });
  await page.goto('/dispatcher/');
  const panel=page.locator('trip-payments');
  await panel.locator('summary').click();
  await panel.locator('[name=kind]').selectOption('REFUND');
  const reference=panel.getByRole('textbox',{name:'Receipt reference'});
  await expect(reference).toHaveValue('W-42');
  await expect(reference).not.toBeEditable();
  await expect(panel.locator('[name=provider]')).toHaveValue('WAVE');
  payments.push({...payments[0],id:12,reference:'W-43'});
  await panel.locator('summary').click();await panel.locator('summary').click();
  await expect(panel.locator('li')).toHaveCount(2);
  await panel.locator('[name=kind]').selectOption('PAYMENT');await panel.locator('[name=kind]').selectOption('REFUND');
  await expect(reference).toHaveValue('');
  await panel.locator('[name=payment]').selectOption({index:2});
  await expect(reference).toHaveValue('W-43');
  await expect(reference).not.toBeEditable();
});
