import {test, expect} from '@playwright/test';

test('an open fare dialog follows a dispatcher route edit',async ({page})=>{
  const place=(id:number,name:string)=>({id,name,detail:'',lat:12.6+id/100,lng:-8,airport:false});
  const pickup=place(1,'Main square'),destination=place(2,'Hotel'),via=place(3,'Station');
  const user={id:16,name:'Test passenger',role:'PASSENGER',email:'test@example.test'};
  let trip={id:42,passengerId:user.id,passengerName:user.name,rideType:'REGULAR',pickup,destination,
    via:null as typeof via|null,pickupAt:new Date().toISOString(),passengers:1,bags:0,notes:'',status:'REQUESTED',
    fareCents:1000,fareRateCentsPerKm:100,fareDiscountPercent:0,distanceKm:10,fareXof:5800,balanceXof:1500,usdToXof:580,version:0};
  await page.route('**/api/**',async route=>{
    const path=new URL(route.request().url()).pathname;
    const data:Record<string,unknown>={'/api/auth/me':user,'/api/locations':[pickup,destination,via],
      '/api/trips':[trip],'/api/trips/42':trip,'/api/fares/quote':{distanceKm:10,usdCents:1000,xofAmount:5800}};
    if(path.endsWith('/photo'))return route.fulfill({status:404,body:''});
    await route.fulfill({json:data[path]??[]});
  });
  await page.goto('/passenger/?trip=42');
  await page.locator('.view-receipt-button').click();
  const receipt=page.getByRole('dialog');
  await expect(receipt).toContainText('USD 10.00');
  await expect(receipt).not.toContainText(/Remaining balance|Refund to review|1,500 CFA/);
  trip={...trip,via,distanceKm:15,fareCents:1500,fareXof:8700,version:1};
  await expect(receipt).toContainText('Station');
  await expect(receipt).toContainText('USD 15.00');
});
