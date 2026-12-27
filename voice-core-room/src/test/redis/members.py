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
        'admin': [room, user, 'MEMBER', 'ROOM_ADMIN_REMOVED'],
        'leave-by-login-session': [user, login],
        'close': [room, size],
    }
    if op == 'expire':
        params[op] = redis('zrangebyscore',base+'heartbeat','-inf',redis('time').splitlines()[0]+'000').splitlines()
    value = redis('eval', load(op), '1', base, 'test', *params[op])
    if value.startswith('{'):
        return json.loads(value)
    if value.startswith(('locked:', 'incorrect:', 'password-required')):
        return value
    assert value in ('ok', 'more', 'invalid', 'closed', 'busy', 'yes', 'no', 'blacklisted', 'denied'), value
    return value

try:
    for room in ('a', 'b'):
        redis('sadd',base+room+':blacklist','ready')
        redis('mset', base+room+':owner', '3', base+room+':access', 'OPEN')
        redis('sadd', base+room+':admins', 'ready', '2')
    redis('mset', base+'c:owner', '3', base+'c:access', 'OPEN')
    redis('sadd', base+'c:admins', 'ready')
    redis('sadd',base+'c:admins','9')
    assert run('join','9','c')=='busy'
    redis('sadd',base+'c:blacklist','ready')
    run('join','9','c')
    run('confirm','9','c')
    redis('srem',base+'c:admins','9')
    # 退房尚未执行时，缓存缺失要求回填，已拉黑不能续期或确认。
    redis('del',base+'c:blacklist')
    assert redis('eval',load('heartbeat'),'1',base,'9','device','90000','c') == '-1'
    redis('sadd',base+'c:blacklist','ready','9')
    assert redis('eval',load('heartbeat'),'1',base,'9','device','90000','c') == '0'
    assert run('join','9','c') == 'blacklisted'
    assert run('confirm','9','c') == 'blacklisted'
    # 有成员但无订阅者，通知保留重试。名单版本保持原值。
    assert redis('eval',load('info-changed'),'1',base,'test','c','{"announcement":null}') == '-1'
    assert redis('get',base+'c:memberVersion') == '1'
    def kick():
        return redis('eval',load('blacklist'),'1',base,'test','c','9','direct','ADMIN','first','ROOM_BLACKLISTED')
    # 对齐 RoomRoleCache.invalidateAdmins，角色变更在通知前已使名单游标失效。
    redis('incr',base+'c:memberVersion')
    task = kick()
    assert task.startswith('revoke:c:')
    assert kick() == ''
    assert redis('get',base+'c:memberVersion') == '3'
    assert redis('get',base+'c:version') == '4'
    assert redis('hlen',base+'c:members') == '0'
    assert redis('eval',load('info-changed'),'1',base,'test','c','{"seatCount":6}') == '5'
    assert redis('zpopmin',base+'heartbeat:revoke').splitlines()[0] == task
    # 解除后不能使用旧会话，迟到任务不能清理新会话或恢复黑名单。
    redis('srem',base+'c:blacklist','9')
    assert run('confirm','9','c') == 'invalid'
    run('join','9','c','new')
    run('confirm','9','c','new')
    assert kick() == ''
    assert redis('eval',load('heartbeat'),'1',base,'9','device','90000','c') == '1'
    run('leave','9','c','new')
    assert redis('zpopmin',base+'heartbeat:revoke').startswith('revoke:c:')
    # 密码房沿用成员快照。锁定与切房必须在一次脚本内完成。
    # 公开房申请尚未验密，转为密码房后需要补验。
    run('join','7')
    redis('set', base+'a:access','PASSWORD')
    assert run('confirm','7') == 'password-required'
    assert run('join', '2')['roomRole'] == 'ADMIN'
    assert run('join', '3')['roomRole'] == 'OWNER'
    run('leave','2')
    run('leave','3')
    run('join','6',room='b')
    run('confirm','6',room='b')
    assert run('join','6') == 'password-required'
    assert run('join','6',request='one',proof='fail') == 'incorrect:2'
    assert run('join','6',request='one',proof='fail') == 'incorrect:2'
    # 改密前已错一次，改密后跨设备再错一次只剩一次机会。
    assert run('join','6',request='two',login='second',proof='fail') == 'incorrect:1'
    assert run('join','6',request='three',proof='fail') == 'locked:3600'
    assert run('join','6',proof='pass').startswith('locked:')
    assert run('join','7',proof='pass')['confirmed'] is False
    # 缩短测试锁的剩余时间，验证再次改密既不解除锁定也不重置倒计时。
    lock = base+'a:password:6:lock'
    assert redis('pexpire',lock,'60000') == '1'
    # 仅改密时无需刷新准入信息，原申请的重试和确认仍有效。
    assert run('join','7',session='retry',proof='fail')['sessionId'] == 'first'
    assert run('confirm','7')['confirmed']
    run('leave','7')
    assert run('join','7') == 'password-required'
    locked = run('join','6',proof='pass')
    assert locked.startswith('locked:') and 0 < int(locked.split(':')[1]) <= 60
    redis('del',lock)
    assert run('join','6',request='first',proof='pass')['sessionId'] == 'first'
    assert run('join','6',request='first')['sessionId'] == 'first'
    assert run('confirm','6')['confirmed']
    run('leave','6')
    # 滚动窗口只移除超过一小时的错误，成功后清零。
    failures = base+'a:password:7:fail'
    redis('zadd',failures,'1','old')
    assert run('join','7',session='a',proof='fail') == 'incorrect:2'
    assert run('join','7',session='b',proof='pass')['sessionId'] == 'b'
    assert redis('exists',failures) == '0'
    run('leave','7',session='b')
    # 并发输错最多返回两次剩余提示，其余均已锁定。
    from concurrent.futures import ThreadPoolExecutor
    with ThreadPoolExecutor(max_workers=5) as pool:
        results = list(pool.map(lambda n: run('join','7',session=str(n),proof='fail'), range(5)))
    assert results.count('incorrect:2') == results.count('incorrect:1') == 1
    assert sum(value.startswith('locked:') for value in results) == 3
    redis('del',base+'a:version',base+'b:version')
    redis('del', base+'a:access')
    assert run('join') == 'busy'
    redis('set', base+'a:access','OPEN')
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
    # 成员仍在且没有订阅者时，角色通知需要补发。
    assert run('admin','2') == 'busy'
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
    run('leave-by-login-session')
    assert redis('hget',base+'user:1','login') == 'new'
    run('leave-by-login-session', login='new')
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
    assert redis('get',base+'a:closed') == '1'
    assert redis('exists',base+'a:owner',base+'a:access',base+'a:admins') == '0'
    assert run('admin') == 'closed'
    # 模拟解散两批之间切房，旧房待清名单不能把新会话踢掉。
    remaining = redis('hkeys',base+'a:closing')
    assert remaining in ('3','5')
    # 分批清理期间用户索引仍在，心跳也不能让已解散房间重新上线。
    beat = resources / 'heartbeat.lua'
    login = redis('hget',base+'user:'+remaining,'login')
    deadline = redis('zscore',base+'heartbeat',remaining)
    assert deadline and login
    assert redis('eval',beat.read_text(),'1',base,remaining,login,'120000','a') == '0'
    assert redis('zscore',base+'heartbeat',remaining) == deadline
    assert redis('zscore',base+'online','a') == ''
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
    for room in ('a','b','c'):
        for suffix in ('owner','access','closed','admins','members','order','version','blacklist','memberVersion'):
            redis('del',base+room+':'+suffix)
    redis('del',base+'a:password:6:lock',base+'a:password:7:lock',base+'user:6:join:device:first')
    redis('del',base+'a:password:6:fail',base+'a:password:7:fail',base+'online',base+'a:deadlines',base+'b:deadlines')
    for user in ('1','2','3','4','5','6','7'):
        redis('del',base+'user:'+user)
    redis('del',base+'user:1:join:device:one',base+'user:1:join:device:two')
    redis('del',base+'heartbeat',base+'heartbeat:revoke')
