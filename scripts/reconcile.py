"""Read-only local control totals. Never outputs names, references or login data."""
from operations import CONFIG, os, re, sp, urlparse

checks={
    'Incomplete migration rows':"SELECT COUNT(*) FROM flyway_schema_history WHERE success=0",
    'Active administrators':"SELECT COUNT(*) FROM users WHERE active AND role='DISPATCHER' AND dispatch_access='ADMINISTRATOR'",
    'Incomplete fare snapshots':"SELECT COUNT(*) FROM trips WHERE status='COMPLETED' AND (completed_at IS NULL OR fare_xof<=0)",
    'Driver payout allocation mismatches':"""
      SELECT COUNT(*) FROM driver_payouts p WHERE driver_id IS NOT NULL AND amount_units<>
      (SELECT COALESCE(SUM(earned_units),0) FROM driver_payout_items i WHERE i.payout_id=p.id)""",
    'Payouts missing CFA conversion':"""SELECT COUNT(*) FROM driver_payouts
        WHERE COALESCE(driver_amount_xof,staff_amount_xof) IS NULL""",
    'Driver payout items with wrong owner or ride state':"""
      SELECT COUNT(*) FROM driver_payout_items i JOIN driver_payouts p ON p.id=i.payout_id JOIN trips t ON t.id=i.trip_id
      WHERE NOT (p.driver_id <=> t.driver_id) OR t.status<>'COMPLETED'""",
    'Confirmed refunds exceeding receipt':"""
      SELECT COUNT(*) FROM trip_transactions p WHERE p.kind='PAYMENT' AND p.amount_xof<
      (SELECT COALESCE(SUM(amount_xof),0) FROM trip_transactions r WHERE r.payment_id=p.id AND r.status='CONFIRMED')""",
    'Unlinked or inconsistent refunds':"""
      SELECT COUNT(*) FROM trip_transactions r LEFT JOIN trip_transactions p ON r.payment_id=p.id
      WHERE r.kind='REFUND' AND r.status='CONFIRMED' AND (p.id IS NULL OR p.status<>'CONFIRMED'
      OR p.kind<>'PAYMENT' OR r.trip_id<>p.trip_id OR r.provider<>p.provider)""",
    'Cancelled trips with retained payment':"""
      SELECT COUNT(*) FROM trips t WHERE t.status='CANCELLED' AND
      (SELECT SUM(IF(kind='PAYMENT',amount_xof,-amount_xof)) FROM trip_transactions x
      WHERE x.trip_id=t.id AND x.status='CONFIRMED')>0""",
    'Completed rides with unmatched net collection':"""
      SELECT COUNT(*) FROM trips t WHERE t.status='COMPLETED' AND t.fare_xof<>
      (SELECT COALESCE(SUM(IF(kind='PAYMENT',amount_xof,-amount_xof)),0) FROM trip_transactions x
      WHERE x.trip_id=t.id AND x.status='CONFIRMED')""",
    'Pending transactions':"SELECT COUNT(*) FROM trip_transactions WHERE status='PENDING'",
    'Active rides missing an available driver or vehicle':"""
      SELECT COUNT(*) FROM trips t LEFT JOIN users u ON t.driver_id=u.id LEFT JOIN vehicles v ON u.vehicle_id=v.id
      WHERE t.status NOT IN ('REQUESTED','COMPLETED','CANCELLED') AND
      (u.id IS NULL OR NOT u.active OR u.blocked OR v.id IS NULL OR NOT v.active OR v.seatbelts<t.passengers)""",
    'Conflicting active ride pairs':"""
      SELECT COUNT(*) FROM trips a JOIN trips b ON a.driver_id=b.driver_id AND a.id<b.id
      WHERE a.status NOT IN ('COMPLETED','CANCELLED') AND b.status NOT IN ('COMPLETED','CANCELLED')
      AND (a.shared_group_id IS NULL OR NOT (a.shared_group_id <=> b.shared_group_id))
      AND ABS(TIMESTAMPDIFF(SECOND,a.pickup_at,b.pickup_at))<5400"""
}

if __name__=='__main__':
    url=urlparse(CONFIG.get('DB_URL','jdbc:mysql://127.0.0.1:3306/airport_shuttle').removeprefix('jdbc:'))
    name=url.path.lstrip('/')
    if url.hostname not in ('localhost','127.0.0.1') or not re.fullmatch('[a-zA-Z0-9_]+',name):
        raise ValueError('Local database required')
    query='START TRANSACTION READ ONLY;\n'+';\n'.join(checks.values())+';\nROLLBACK;'
    results=sp.check_output(['mysql','--no-defaults','-h127.0.0.1','-P'+str(url.port or 3306),
            '-u'+CONFIG.get('DB_USER','airport_shuttle'),'-BN',name],input=query,text=True,
            env=dict(os.environ,MYSQL_PWD=CONFIG['DB_PASSWORD']))
    for title,count in zip(checks,results.splitlines(),strict=True):
        print(title,int(count))
