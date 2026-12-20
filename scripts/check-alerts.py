"""Exercise the local monitor without sending desktop notifications."""
import json, tempfile, urllib.error
from pathlib import Path
from unittest.mock import patch
import operations

with tempfile.TemporaryDirectory() as directory:
    root=Path(directory)
    log=root/'app.log'
    log.write_text('')
    messages=[]
    with patch.object(operations,'STATE',root),patch.object(operations,'LOG',log),patch.object(operations,'alert',messages.append),patch.object(operations.urllib.request,'urlopen') as api:
        api.side_effect=urllib.error.URLError('unavailable')
        for i in range(4): operations.watch()
        assert len(messages)==1
        api.side_effect=None
        api.return_value.__enter__.return_value.read.return_value=b'{"status":"ok"}'
        log.write_text('SHUTTLE_ALERT payment failure\nSHUTTLE_ALERT Audit error\nSHUTTLE_ALERT database\n')
        operations.watch()
        assert len(messages)==5 and any('payment' in m for m in messages)
        with log.open('a') as out: print('SHUTTLE_ALERT payment failure',file=out)
        operations.watch()
        assert len(messages)==5
        assert json.loads((root/'health.json').read_text())['failures']==0
        print('Outage, recovery, payment, audit and database alert checks passed')
