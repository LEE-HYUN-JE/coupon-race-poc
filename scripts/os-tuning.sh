#!/bin/bash
# Stage 2 튜닝 단계 2-3: OS 파라미터 적용
# macOS용. Linux는 sysctl 파라미터 이름이 다름.
#
# 적용 전/후 TPS 비교를 위해 stage2-redis.js 를 반복 실행하세요.

set -e

echo "▶ 현재 OS 파라미터 확인..."
echo "somaxconn: $(sysctl kern.ipc.somaxconn 2>/dev/null || echo 'N/A (Linux: net.core.somaxconn)')"

if [[ "$OSTYPE" == "darwin"* ]]; then
    echo ""
    echo "▶ macOS OS 튜닝 적용..."
    sudo sysctl -w kern.ipc.somaxconn=65535
    sudo sysctl -w kern.ipc.maxsockbuf=8388608
    echo "완료. 재부팅 시 초기화됩니다."

elif [[ "$OSTYPE" == "linux-gnu"* ]]; then
    echo ""
    echo "▶ Linux OS 튜닝 적용..."
    sudo sysctl -w net.core.somaxconn=65535
    sudo sysctl -w net.ipv4.tcp_max_syn_backlog=65535
    sudo sysctl -w net.ipv4.ip_local_port_range="1024 65535"
    sudo sysctl -w net.ipv4.tcp_tw_reuse=1
    echo "완료. 재부팅 시 초기화됩니다. /etc/sysctl.conf 에 추가하면 영구 적용."
fi

echo ""
echo "▶ ulimit 확인 (파일 디스크립터):"
ulimit -n
echo "권장값: 65535. 낮으면 'ulimit -n 65535' 실행"
