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
const acceptElectedPrimary = process.env.TARANTINO_ACCEPT_ELECTED_PRIMARY === 'true';
function ready(primary) {
    return acceptElectedPrimary ? hosts.includes(primary) : primary === hosts[0];
}
while (!ready(db.hello().primary)) {
    if (Date.now() > deadline) {
        print(`No expected primary of ${REPLICA_SET} after ${WAIT_MILLIS / 1000} s`);
        quit(1);
    }
    sleep(POLL_MILLIS);
}
print(`${db.hello().primary} is the primary of ${REPLICA_SET}`);
