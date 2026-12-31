# Financial Logic Engine Kernel

> **언어:** [한국어](README.ko.md) | [English](README.md)

Financial Logic Engine Kernel은 입력된 재무 표현식을 컴파일하고 평가하는 독립적인 Java 17 라이브러리입니다. 구성 가능한 소수 정책, 재사용 가능한 컴파일된 계획, 입력 바인딩 및 구조화된 결과, 규칙 테이블과 규칙 세트, 버전화된 스칼라 함수 SPI를 제공합니다.

## 프로젝트 목적

Financial Logic Engine Kernel은 재무 계산 로직을 비즈니스 시스템과 분리하여, 통화 계산이 주변 애플리케이션과 독립적으로 표현, 컴파일, 평가될 수 있도록 합니다. 커널은 다음과 같은 목적으로 설계되었습니다.

- **정확하고 결정적이며 재현 가능한 재무 계산** — `BigDecimal` 소수 산술과 구성 가능한 나눗셈 및 반올림 정책을 사용합니다.
- **독립적이고 재사용 가능한 Java 라이브러리** — 런타임 의존성이 없습니다.
- **표현식 및 비즈니스 규칙 처리** — 컴파일된 계획, 입력 바인딩, 구조화된 결과를 통해 처리합니다.
- **장기적 발전** — 금융수학, 금융상품 평가, 리스크 분석으로의 발전 방향을 가집니다.

Kernel은 계산의 정확성과 결정론에 엄격하게 집중합니다. 런타임 오케스트레이션, 어댑터 통합, 배포 문제는 범위 외에 둡니다.

## 기능

- **표현식 컴파일 및 평가** — 입력 및 결과 타입이 지정된 재사용 가능한 계획으로 산술 및 논리 표현식을 컴파일합니다.
- **소수 산술** — `BigDecimal` 정밀도의 구성 가능한 나눗셈 및 반올림 정책을 제공합니다.
- **입력 바인딩 및 결과** — 입력 스키마를 선언하고 값을 바인딩하며 구조화된 `TypedResult` 결과를 수신합니다.
- **규칙 테이블 및 규칙 세트** — 순서 있는 규칙 일치와 메타데이터와 함께 표 기반 의사 결정 로직을 평가합니다.
- **스칼라 함수 SPI** — 버전화된 스칼라 함수(ABS, MIN, MAX, POWER, ROUND, SIGN, actual-days)로 커널을 확장합니다.
- **런타임 의존성 없음** — Kernel JAR에는 외부 의존성이 없습니다.

## 요구 사항

- Java 17 이상
- Gradle 8.14.4 (래퍼 제공)

## 빌드

```sh
./gradlew --no-daemon build
```

성공 시 `build/libs/engine-kernel-0.1.0.jar`이(가) 생성됩니다.

## 빠른 시작

다음 내용을 `QuickStart.java`로 저장합니다.

```java
import com.finlogic.engine.api.CompileResult;
import com.finlogic.engine.api.Engine;
import com.finlogic.engine.api.EngineConfig;
import com.finlogic.engine.api.NumericPolicy;
import com.finlogic.engine.api.TypedResult;

public class QuickStart {
    public static void main(String[] args) {
        Engine kernel = Engine.initialize(EngineConfig.withScalarFunctions());
        CompileResult compiled = kernel.compileArithmeticWithPolicy(
            "2 + 3 * 4", NumericPolicy.defaults()
        );
        if (!(compiled instanceof CompileResult.Success success)) {
            throw new IllegalStateException("Compilation failed: " + compiled);
        }

        TypedResult evaluated = kernel.evaluate(success.plan());
        if (!(evaluated instanceof TypedResult.Success result)) {
            throw new IllegalStateException("Evaluation failed: " + evaluated);
        }

        System.out.println(result.value().asDecimal().stripTrailingZeros().toPlainString());
    }
}
```

컴파일 및 실행:

```sh
# Linux / macOS
javac --release 17 -cp build/libs/engine-kernel-0.1.0.jar -d build/quickstart QuickStart.java
java -cp "build/quickstart:build/libs/engine-kernel-0.1.0.jar" QuickStart

# Windows PowerShell
javac --release 17 -cp build/libs/engine-kernel-0.1.0.jar -d build/quickstart QuickStart.java
java -cp "build/quickstart;build/libs/engine-kernel-0.1.0.jar" QuickStart
```

예상 출력: `14`

## 프로젝트 구조

```
src/main/java/com/finlogic/engine/
├── api/           # 공개 API: Engine, 정책, 결과, 규칙
├── functions/     # 기본 제공 스칼라 함수 구현
├── internal/      # 컴파일러, 평가기, 파서, 렉서 (내부)
└── spi/           # 스칼라 함수 SPI
```

## 테스트

합성 테스트 모음을 실행합니다.

```sh
./gradlew --no-daemon test
```

테스트는 산술, 스키마 바인딩, 규칙 테이블, 스칼라 함수, 독립 실행을 다룹니다. 합성 테스트 계획은 [TEST_PLAN.md](TEST_PLAN.md)를 참고하세요.

## 릴리스 노트

v0.1.0 릴리스 노트는 [CHANGELOG.md](CHANGELOG.md)를 참고하세요.

## 로드맵

장기 개발 방향은 [ROADMAP.md](ROADMAP.md)를 참고하세요.

## 라이선스

Apache-2.0 — 자세한 내용은 [LICENSE](LICENSE)를 참고하세요.

Copyright 2026 kbgkim
