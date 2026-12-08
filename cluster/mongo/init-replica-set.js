const REPLICA_SET = 'tarantino-rs';
const PREFERRED_PRIORITY = 2;
const OTHER_PRIORITY = 1;
const WAIT_MILLIS = 300000;
const POLL_MILLIS = 1000;
const NOT_YET_INITIALIZED = 'NotYetInitialized';

const hosts = process.env.TARANTINO_MONGO_URI.split('//')[1].split('/')[0].split(',');

function initiated() {
    try {
        rs.status();
        return true;
    } catch (error) {
        if (error.codeName === NOT_YET_INITIALIZED) {
            return false;
        }
        throw error;
    }
}

if (!initiated()) {
    rs.initiate({
        _id: REPLICA_SET,
        members: hosts.map((host, index) => ({
            _id: index,
            host: host,
            priority: index === 0 ? PREFERRED_PRIORITY : OTHER_PRIORITY
        }))
    });
}

const deadline = Date.now() + WAIT_MILLIS;
while (db.hello().primary !== hosts[0]) {
    if (Date.now() > deadline) {
        print(`${hosts[0]} is not the primary of ${REPLICA_SET} after ${WAIT_MILLIS / 1000} s`);
        quit(1);
    }
    sleep(POLL_MILLIS);
}
print(`${hosts[0]} is the primary of ${REPLICA_SET}`);
