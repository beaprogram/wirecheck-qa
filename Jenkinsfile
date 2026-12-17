// Nightly regression. The agent needs Java 21, Docker with Compose, Chrome, jq, htpasswd, Node.js, and
// JMeter 5.6.3.
pipeline {
    agent any
    options {
        disableConcurrentBuilds()
        skipDefaultCheckout()
        timeout(time: 90, unit: 'MINUTES')
        buildDiscarder(logRotator(numToKeepStr: '14', artifactNumToKeepStr: '7'))
    }
    triggers { cron('H 2 * * *') }
    parameters {
        choice(name: 'PERFORMANCE_PROFILE', choices: ['load', 'smoke', 'stress', 'contention'],
               description: 'The load profile has speed limits for the reference computer.')
    }
    stages {
        stage('Checkout') {
            steps {
                deleteDir()
                checkout scm
                // The upgrade check starts from the latest tag.
                sh 'git fetch --tags --force'
            }
        }
        stage('Secret scan') { steps { sh './scripts/run-secret-scan.sh' } }
        stage('Build and service tests') { steps { sh './mvnw -B clean verify' } }
        stage('Smoke') { steps { sh './scripts/run-api-tests.sh smoke' } }
        stage('API and scenarios') { steps { sh './scripts/run-api-tests.sh full' } }
        stage('Browser with local Chrome') { steps { sh './scripts/run-api-tests.sh ui' } }
        stage('Browser in the Selenium container') { steps { sh './scripts/run-api-tests.sh ui -Dbrowser.mode=remote' } }
        stage('Release checks') { steps { sh './scripts/run-release-tests.sh' } }
        stage('Postman') { steps { sh './scripts/run-postman-tests.sh' } }
        // The shell does not have the parameter on the first build of a new job, but params has its default.
        stage('Performance') { steps { sh "./scripts/run-performance-tests.sh ${params.PERFORMANCE_PROFILE}" } }
    }
    post {
        always {
            junit testResults: 'wire-service/target/surefire-reports/TEST-*.xml, .local/**/TEST-*.xml, .local/**/newman.xml', allowEmptyResults: true
            archiveArtifacts artifacts: '.local/**/*.log, .local/**/*.txt, .local/**/summary.md, .local/**/*.jtl, .local/**/allure-results/**', allowEmptyArchive: true
        }
    }
}
