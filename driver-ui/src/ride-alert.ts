import {Capacitor,registerPlugin} from '@capacitor/core';
import type {Trip} from './api';

const alert=registerPlugin<{play():Promise<void>}>('RideAlert');
export const android=Capacitor.getPlatform()==='android';
export const playRideSound=()=>alert.play();

export function newOffer(previous:Trip[],current:Trip[],driverId:number,now=Date.now()){
 const key=(t:Trip)=>t.id+'-'+t.offerUntil;
 const pending=(t:Trip)=>t.status==='ASSIGNED'&&t.driverId===driverId;
 const seen=new Set(previous.filter(pending).map(key));
 return current.some(t=>pending(t)&&(!t.offerUntil||Date.parse(t.offerUntil)>now)&&!seen.has(key(t)));
}
