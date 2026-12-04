timeout(time: 120, unit: 'MINUTES') {
    node {
        timestamps {
            withEnv([
                'APP_NAME=aiphoto',
                'COMPOSE_PROJECT_NAME=aiphoto',
                // Jenkins 外部凭据沿用原 ID。
                'PRODUCTION_ENV_CREDENTIAL_ID=memoryvault-production-env',
                "PREVIOUS_IMAGES_FILE=.aiphoto-previous-images-${env.BUILD_NUMBER}",
            ]) {
                boolean buildCompleted = false
                try {
                    stage('Checkout') {
                        echo '正在从 GitHub 拉取 main 分支。'
                        git branch: 'main', url: 'git@github.com:beishan/aiphoto.git'
                        // Existing job parameters arrive as environment variables. Keep LAN defaults
                        // for jobs without parameters and let deploy.sh read storage and GPU defaults.
                        env.NAS_HOST = env.NAS_HOST ?: '192.168.31.155'
                        env.FRONTEND_PORT = env.FRONTEND_PORT ?: '8391'
                        env.BACKEND_PORT = env.BACKEND_PORT ?: '8392'
                        def appVersion = readFile('VERSION').trim()
                        if (!(appVersion ==~ /\d+\.\d+\.\d+/)) {
                            error("VERSION 必须使用语义化版本号（例如 0.2.2），当前值：${appVersion}")
                        }
                        def shortCommit = sh(script: 'git rev-parse --short=12 HEAD', returnStdout: true).trim()
                        def subject = sh(script: 'git log -1 --pretty=%s', returnStdout: true).trim().replaceAll(/\s+/, ' ')
                        def title = subject.length() > 48 ? "${subject.take(48)}…" : subject
                        env.APP_VERSION = appVersion
                        env.RELEASE_TAG = "${appVersion}-${env.BUILD_NUMBER}-${shortCommit}"
                        env.BACKEND_IMAGE = "aiphoto-backend:${env.RELEASE_TAG}"
                        env.FRONTEND_IMAGE = "aiphoto-frontend:${env.RELEASE_TAG}"
                        env.AI_IMAGE = "aiphoto-ai:${env.RELEASE_TAG}"
                        currentBuild.displayName = "#${env.BUILD_NUMBER} v${appVersion} ${title ?: shortCommit}"
                        currentBuild.description = "版本 ${appVersion} · 提交 ${shortCommit}"
                    }

                    stage('Validate') {
                        runDeployment('validate')
                    }

                    if (!params.SKIP_TESTS) {
                        stage('Backend Test') {
                            try {
                                runDeployment('test')
                            } finally {
                                sh 'docker image rm "aiphoto-backend-test:${RELEASE_TAG}" >/dev/null 2>&1 || true'
                            }
                        }
                    }

                    stage('Build Images') {
                        runDeployment('build')
                    }

                    stage('Deploy') {
                        withCredentials([file(credentialsId: env.PRODUCTION_ENV_CREDENTIAL_ID, variable: 'AIPHOTO_ENV_FILE')]) {
                            sh './scripts/deploy.sh deploy "$AIPHOTO_ENV_FILE" "$PREVIOUS_IMAGES_FILE"'
                        }
                    }

                    stage('LAN Health Check') {
                        sh '''
                            set -eu
                            check_url() {
                                name="$1"
                                url="$2"
                                attempt=1
                                while [ "$attempt" -le 24 ]; do
                                    status="$(curl -sS -o /dev/null -w '%{http_code}' --connect-timeout 5 --max-time 10 "$url" || true)"
                                    if [ "$status" = "200" ]; then
                                        echo "${name} health check passed: ${url}"
                                        return 0
                                    fi
                                    echo "${name} returned ${status:-curl-error}; retry ${attempt}/24"
                                    sleep 5
                                    attempt=$((attempt + 1))
                                done
                                return 1
                            }
                            check_url backend "http://${NAS_HOST}:${BACKEND_PORT}/actuator/health"
                            check_url frontend "http://${NAS_HOST}:${FRONTEND_PORT}/health"
                        '''
                    }
                    buildCompleted = true
                } catch (Exception failure) {
                    try {
                        if (fileExists(env.PREVIOUS_IMAGES_FILE)) {
                            withCredentials([file(credentialsId: env.PRODUCTION_ENV_CREDENTIAL_ID, variable: 'AIPHOTO_ENV_FILE')]) {
                                sh './scripts/rollback.sh "$AIPHOTO_ENV_FILE" "$PREVIOUS_IMAGES_FILE"'
                            }
                        }
                    } catch (Exception rollbackFailure) {
                        echo '自动回滚失败，请检查 Jenkins 日志。'
                    }
                    throw failure
                } finally {
                    // 保留脚本和状态文件，直至部署后处理或回滚结束。
                    try {
                        if (buildCompleted) {
                            finishRelease()
                        }
                    } finally {
                        cleanWs()
                    }
                }
            }
        }
    }
}

def runDeployment(String action) {
    withCredentials([file(credentialsId: env.PRODUCTION_ENV_CREDENTIAL_ID, variable: 'AIPHOTO_ENV_FILE')]) {
        sh './scripts/deploy.sh ' + action + ' "$AIPHOTO_ENV_FILE"'
    }
}

def finishRelease() {
    stage('Save Storage Mappings') {
        catchError(buildResult: 'SUCCESS', stageResult: 'UNSTABLE', catchInterruptions: false,
                message: '部署和健康检查已通过，但 NAS 存储映射保存失败。') {
            withCredentials([file(credentialsId: env.PRODUCTION_ENV_CREDENTIAL_ID, variable: 'AIPHOTO_ENV_FILE')]) {
                sh './scripts/deploy.sh save-storage-mappings "$AIPHOTO_ENV_FILE"'
            }
        }
    }
    stage('Clean Release Images') {
        catchError(buildResult: 'SUCCESS', stageResult: 'UNSTABLE', catchInterruptions: false,
                message: '部署和健康检查已通过，但历史镜像清理未完成，请查看清理日志。') {
            withCredentials([file(credentialsId: env.PRODUCTION_ENV_CREDENTIAL_ID, variable: 'AIPHOTO_ENV_FILE')]) {
                sh './scripts/deploy.sh cleanup "$AIPHOTO_ENV_FILE" "$PREVIOUS_IMAGES_FILE"'
            }
        }
    }
    echo "aiphoto ${env.RELEASE_TAG} 构建和部署成功。"
}
