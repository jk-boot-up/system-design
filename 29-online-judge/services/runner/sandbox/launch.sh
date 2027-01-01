#!/bin/bash
# Starts one program inside the cage and reports what it used.
#   launch.sh <user id> <report file> <cpu seconds> <processes> <address space in KiB, or unlimited> <folder> <command...>
# This shell stays outside as the parent: it runs as another user, so the program can neither signal it nor write to its report.
uid=$1 report=$2 cpu=$3 processes=$4 space=$5 folder=$6
shift 6
exec 3>"$report"
cd "$folder" || exit 126
exec 4>&2 2>/dev/null                                    # this shell says nothing itself: what it remarks about a killed program is not that program's output
started=$EPOCHREALTIME
(
  exec 2>&4 3>&- 4>&-                                  # the program gets its three standard streams and nothing else
  echo 1000 > /proc/self/oom_score_adj                 # if the container runs out of memory, the kernel takes this one first
  ulimit -c 0 -f 4096 -n 128 -t "$cpu" -u "$processes" # no core files, small files, few descriptors, seconds of processor, tasks
  ulimit -v "$space"
  # Leaving user 0 also drops every capability; "no new privileges" makes sure that no file brings one back.
  exec setpriv --reuid "$uid" --regid "$uid" --clear-groups --inh-caps=-all --no-new-privs -- \
    /usr/bin/env -i PATH=/opt/java/openjdk/bin:/usr/bin:/bin LANG=C.UTF-8 HOME=/nonexistent "$@"
)
code=$? ended=$EPOCHREALTIME
{
  echo "exit $code"
  echo "wall $(( (${ended/./} - ${started/./}) / 1000 ))"
  times                                                # two lines: this shell, then everything it waited for, as the kernel accounted it
} >&3
