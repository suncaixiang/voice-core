"""Run with python3 members.py /path/to/redis-cli /path/to/test.sock."""
import json
import subprocess
import sys
import uuid
from pathlib import Path

resources = Path(__file__).resolve().parents[2] / 'main/resources/lua/room'

def load(entry):
    # 与 RedisScripts.load 保持相同的一层公共片段加载顺序。
    lines = (resources / (entry + '.lua')).read_text().splitlines()
    return '\n'.join((resources / line.split()[-1]).read_text() if line.startswith('-- @include ') else line for line in lines)

base = '{test-' + uuid.uuid4().hex + '}:'

def redis(*args):
    return subprocess.check_output([sys.argv[1], '-s', sys.argv[2], '--raw', *args], text=True).strip()

def run(op, user='1', room='a', session='first', login='device', start='0', size='2', request='', proof=''):
    params = {
        'join': [room, user, login, session, 'MEMBER', start, request, proof, '30000', '300'],
        'confirm': [room, user, login, session, 'MEMBER', '90000'],
        'leave': [room, user, login, session],
        'admin': [room, user, 'MEMBER'],
        'invalidate-login': [user, login],
        'close': [room, size],
    }
    if op == 'expire':
        params[op] = redis('zrangebyscore',base+'heartbeat','-inf',redis('time').splitlines()[0]+'000').splitlines()
    value = redis('eval', load(op), '1', base, 'test', *params[op])
    if value.startswith('{'):
        return json.loads(value)
    if value.startswith(('locked:', 'incorrect:', 'password-required')):
        return value
    assert value in ('ok', 'more', 'invalid', 'closed', 'busy', 'yes', 'no', 'denied'), value
    return value

try:
    for room in ('a', 'b'):
        redis('hset', base+room+':info', 'owner', '3', 'access', 'OPEN')
        redis('sadd', base+room+':admins', 'ready', '2')
    # 密码房沿用成员快照。锁定与切房必须在一次脚本内完成。
    redis('hset', base+'a:info','access','PASSWORD','passwordVersion','1')
    assert run('join', '2')['roomRole'] == 'ADMIN'
    assert run('join', '3')['roomRole'] == 'OWNER'
    run('leave','2')
    run('leave','3')
    run('join','6',room='b')
    run('confirm','6',room='b')
    assert run('join','6') == 'password-required'
    assert run('join','6',proof='pass:0') == 'password-required'
    assert run('join','6',request='one',proof='fail:1') == 'incorrect:2'
    assert run('join','6',request='one',proof='fail:1') == 'incorrect:2'
    assert run('join','6',request='two',login='second',proof='fail:1') == 'incorrect:1'
    assert run('join','6',request='three',proof='fail:1') == 'locked:3600'
    assert run('join','6',proof='pass:1').startswith('locked:')
    assert run('join','7',proof='pass:1')['confirmed'] is False
    redis('hset',base+'a:info','passwordVersion','2')
    assert run('confirm','7') == 'password-required'
    assert run('join','6',request='first',proof='pass:2')['sessionId'] == 'first'
    assert run('join','6',request='first')['sessionId'] == 'first'
    assert run('confirm','6')['confirmed']
    redis('hset',base+'a:info','passwordVersion','3')
    run('leave','6')
    # 滚动窗口只移除超过一小时的错误，成功后清零。
    failures = base+'a:password:3:7:fail'
    redis('zadd',failures,'1','old')
    assert run('join','7',session='a',proof='fail:3') == 'incorrect:2'
    assert run('join','7',session='b',proof='pass:3')['sessionId'] == 'b'
    assert redis('exists',failures) == '0'
    run('leave','7',session='b')
    # 并发输错最多返回两次剩余提示，其余均已锁定。
    from concurrent.futures import ThreadPoolExecutor
    with ThreadPoolExecutor(max_workers=5) as pool:
        results = list(pool.map(lambda n: run('join','7',session=str(n),proof='fail:3'), range(5)))
    assert results.count('incorrect:2') == results.count('incorrect:1') == 1
    assert sum(value.startswith('locked:') for value in results) == 3
    redis('del',base+'a:version',base+'b:version')
    redis('hdel', base+'a:info','access')
    assert run('join') == 'busy'
    redis('hset', base+'a:info','access','OPEN')
    assert redis('hlen',base+'a:members') == '0'
    pending = run('join', request='one')
    assert redis('hexists',base+'a:members','1') == '0'
    assert pending['onlineCount'] == 0 and pending['roomNo'] == 'a' and 'roomId' not in pending
    assert run('confirm')['version'] == 1
    assert run('confirm')['version'] == 1
    assert redis('hexists',base+'a:members','1') == '1'
    assert redis('hexists',base+'b:members','1') == '0'
    assert run('join', session='repeat', request='one')['sessionId'] == 'first'
    assert run('join',session='fresh',request='two')['sessionId'] == 'fresh'
    run('leave')
    assert run('confirm',session='fresh')['confirmed']
    assert run('join',request='one') == 'invalid'
    for u in ('2', '3', '4', '5'):
        run('join', u)
        run('confirm', u)
    redis('srem', base+'a:admins','2')
    assert run('admin','2') == 'ok'
    redis('sadd', base+'a:admins','2')
    # 会话查询、身份校验、成员优先排序和分页由 RoomMemberStoreTest 通过 Redisson 验证。
    assert redis('hlen',base+'a:members') == '5'
    run('join', room='b', session='next')
    assert redis('zrange',base+'heartbeat:revoke','0','0').startswith('revoke:a:')
    assert run('confirm') == 'invalid'
    run('leave')
    assert run('confirm', room='b', session='next')['onlineCount'] == 1
    run('join', room='b', login='new', session='other')
    run('leave', room='b', session='next')
    assert run('confirm', room='b', login='new', session='other')['onlineCount'] == 1
    # 旧登录清理迟到时，新设备仍能使用已确认会话。
    run('invalidate-login')
    assert redis('hget',base+'user:1','login') == 'new'
    run('invalidate-login', login='new')
    assert redis('exists',base+'user:1') == '0'
    run('leave','2')
    run('leave','2')
    assert redis('zscore',base+'a:order','2') == ''
    redis('zadd',base+'heartbeat','1','4')
    assert redis('zscore',base+'heartbeat','4') == '1'
    redis('zadd',base+'heartbeat','1','missing-index')
    run('expire')
    assert redis('zscore',base+'heartbeat','missing-index') == ''
    assert redis('zscore',base+'heartbeat','4') == ''
    assert redis('hlen',base+'a:members') == '2'
    version = int(redis('get',base+'a:version'))
    assert run('close',size='1') == 'more'
    # 模拟解散两批之间切房，旧房待清名单不能把新会话踢掉。
    remaining = redis('hkeys',base+'a:closing')
    assert remaining in ('3','5')
    run('join',remaining,room='b',session='moved')
    assert run('confirm',remaining,room='b',session='moved')['confirmed']
    assert run('close',size='1') == 'ok'
    assert redis('hget',base+'user:'+remaining,'room') == 'b'
    assert redis('exists',base+'a:closing') == '0'
    run('close')
    assert int(redis('get',base+'a:version')) == version + 1
    assert redis('hlen',base+'a:members') == '0'
    assert run('join') == 'closed'
    print('room member lifecycle passed')
finally:
    for room in ('a','b'):
        for suffix in ('info','admins','members','order','version'):
            redis('del',base+room+':'+suffix)
    redis('del',base+'a:password:1:6:lock',base+'a:password:3:7:lock',base+'user:6:join:device:first')
    redis('del',base+'a:password:1:6:fail',base+'a:password:3:7:fail',base+'online',base+'a:deadlines',base+'b:deadlines')
    for user in ('1','2','3','4','5','6','7'):
        redis('del',base+'user:'+user)
    redis('del',base+'user:1:join:device:one',base+'user:1:join:device:two')
    redis('del',base+'heartbeat',base+'heartbeat:revoke')
