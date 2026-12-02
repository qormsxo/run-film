# /api 로 넘기는 요청에 붙이는 헤더. 백엔드(server.forward-headers-strategy=framework)가 원래 주소를 알 수 있다.
proxy_set_header Host $host;
proxy_set_header X-Real-IP $client_ip;
proxy_set_header X-Forwarded-For $client_ip;
proxy_set_header X-Forwarded-Proto $forwarded_proto;
