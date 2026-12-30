#!/bin/bash
# 같은 서버 두 대를 균형기 뒤에 두고 한 대씩 바꿔 켠다. 저장소 맨 위에서 돌린다.
#   ops/servers.sh up        두 대와 균형기를 켠다. 손님은 http://localhost:8000 으로 들어온다. up a라고 하면 한 대만 켠다
#   ops/servers.sh deploy    한 대씩, 손님을 다른 쪽으로 돌려 놓고 새로 켠다
#   ops/servers.sh restart   한 대씩, 손님을 돌리지 않고 껐다 켠다 (견주어 보려고 둔 것)
#   ops/servers.sh crash a   한 대를 갑자기 죽인다. 다시 켜려면 ops/servers.sh start a
#   ops/servers.sh down      모두 끈다
set -e
cd "$(dirname "$0")/.."
run=target/ops
mkdir -p $run
declare port_a=8081 port_b=8082

start() {
  local port=port_$1
  cp target/air-ticketing-study-*.jar $run/$1.jar                # 켜 둔 서버의 jar를 덮어쓰지 않게 서버마다 따로 둔다
  nohup java ${AIR_JAVA:--Xmx512m} -jar $run/$1.jar --server.port=${!port} --server.forward-headers-strategy=native > $run/$1.log 2>&1 &   # 균형기가 적어 준 손님의 주소를 쓴다
  echo $! > $run/$1.pid
  until curl -fs "http://127.0.0.1:${!port}/actuator/health/readiness" > /dev/null; do
    kill -0 "$(cat $run/$1.pid)" || { tail -20 $run/$1.log; exit 1; }
    sleep 0.3
  done
  echo "$(date +%T) 서버 $1 켜짐"
}

# 받은 요청을 마치고 꺼진다(스프링 부트의 graceful shutdown).
stop() {
  local pid; pid=$(cat $run/$1.pid)
  kill "$pid" 2> /dev/null || true
  while kill -0 "$pid" 2> /dev/null; do sleep 0.1; done
  rm $run/$1.pid
  echo "$(date +%T) 서버 $1 꺼짐"
}

tell() { docker exec air-balancer sh -c "echo '$1' | nc 127.0.0.1 9999"; }
send() { for path in air line; do tell "set server $path/$1 state $2" > /dev/null; done; }   # 특가 줄은 길이 따로 있다
working() { tell "show stat" | awk -F, -v s="$1" '$2 == s { n += $5 } END { print n + 0 }'; }
healthy() { tell "show stat" | awk -F, -v s="$1" '$2 == s && $18 != "UP" { no = 1 } END { print no ? "NO" : "UP" }'; }

case $1 in
  up)
    for s in ${2:-a b}; do start $s & all+=($!); done
    for one in "${all[@]}"; do wait $one; done
    if [ "$(uname)" = Darwin ]; then net="-p 127.0.0.1:8000:8000"; host=host.docker.internal; else net="--network host"; host=127.0.0.1; fi
    docker run -d --name air-balancer $net -e AIR_HOST=$host -v "$PWD/ops/haproxy.cfg:/usr/local/etc/haproxy/haproxy.cfg:ro" haproxy:3.2-alpine > /dev/null
    until curl -fs http://127.0.0.1:8000/actuator/health/readiness > /dev/null; do
      [ "$(docker inspect -f '{{.State.Running}}' air-balancer)" = true ] || { docker logs air-balancer; exit 1; }
      sleep 0.3
    done
    echo "준비됨: http://localhost:8000" ;;
  start) start "$2" ;;
  deploy)
    for s in a b; do
      send $s drain                                                # 새 요청은 다른 서버로 보낸다
      until [ "$(working $s)" = 0 ]; do sleep 0.1; done            # 받아 둔 요청이 끝나기를 기다린다
      stop $s
      start $s
      send $s ready
      until [ "$(healthy $s)" = UP ]; do sleep 0.2; done
    done ;;
  restart) for s in a b; do stop $s; start $s; until [ "$(healthy $s)" = UP ]; do sleep 0.2; done; done ;;
  crash) kill -9 "$(cat $run/$2.pid)"; echo "$(date +%T) 서버 $2 죽음" ;;
  down) docker rm -f air-balancer > /dev/null; for s in a b; do if [ -f $run/$s.pid ]; then stop $s; fi; done ;;
  *) sed -n 2,7p "$0" ;;
esac
