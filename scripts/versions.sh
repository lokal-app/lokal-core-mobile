# shellcheck shell=bash
# How Core's versions are ordered. scripts/check-version-change.sh and scripts/release-core.sh source this.

# later_version <old> <new>: whether <new> comes after <old>, as versions are ordered: 2.1.0 after 2.0.9, 2.2.0 after
# 2.2.0-rc.1, and rc.10 after rc.2.
later_version() {
    node -e '
        const parse = (version) => {
            const dash = version.indexOf("-");
            // BigInt: a Number rounds one past 16 digits.
            const numbers = (dash < 0 ? version : version.slice(0, dash)).split(".").map(BigInt);
            return [numbers, dash < 0 ? null : version.slice(dash + 1).split(".")];
        };
        const isNumber = (part) => /^[0-9]+$/.test(part);
        const compareParts = (a, b) => {
            if (a === b) return 0;
            if (a === undefined || b === undefined) return a === undefined ? -1 : 1;
            if (isNumber(a) !== isNumber(b)) return isNumber(a) ? -1 : 1;
            if (isNumber(a)) [a, b] = [BigInt(a), BigInt(b)];
            return a < b ? -1 : a > b ? 1 : 0;
        };
        const [oldNumbers, oldRest] = parse(process.argv[1]);
        const [newNumbers, newRest] = parse(process.argv[2]);
        let order = 0;
        for (let i = 0; i < 3 && !order; i++) order = oldNumbers[i] < newNumbers[i] ? -1 : oldNumbers[i] > newNumbers[i] ? 1 : 0;
        // A pre-release comes before its final version.
        if (!order && (!oldRest || !newRest)) order = oldRest ? -1 : newRest ? 1 : 0;
        else for (let i = 0; !order && i < Math.max(oldRest?.length ?? 0, newRest?.length ?? 0); i++) order = compareParts(oldRest[i], newRest[i]);
        process.exit(order < 0 ? 0 : 1);
    ' "$1" "$2"
}
