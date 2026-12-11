import argparse
import asyncio
import logging
import signal
import uuid

from app.core.config import settings
from app.db.session import close_database, initialize_database
from app.models.ai_job import AIJob
from app.services.ai_job_queue import (
    claim_next_job,
    complete_job,
    fail_or_retry_job,
    load_claimed_job,
    recover_expired_jobs,
    release_job_for_shutdown,
    renew_lease,
)
from app.services.decomposition import (
    PermanentAIError,
    TransientAIError,
    generate_decomposition,
)

logger = logging.getLogger("cadence.ai_worker")


class AIWorker:
    def __init__(self) -> None:
        self.worker_id = f"cadence-worker-{uuid.uuid4()}"
        self._stop = asyncio.Event()
        self._active_job_id: str | None = None

    def request_stop(self) -> None:
        self._stop.set()

    async def run(self, *, once: bool = False) -> None:
        await initialize_database()
        logger.info("AI Worker started (%s)", self.worker_id)
        last_recovery = 0.0

        try:
            while not self._stop.is_set():
                loop_time = asyncio.get_running_loop().time()
                if loop_time - last_recovery >= 30:
                    recovered = await recover_expired_jobs()
                    if recovered:
                        logger.warning("Recovered %s jobs with expired leases", recovered)
                    last_recovery = loop_time

                job_id = await claim_next_job(self.worker_id)
                if job_id is None:
                    if once:
                        return
                    try:
                        await asyncio.wait_for(
                            self._stop.wait(),
                            timeout=settings.ai_worker_poll_interval_seconds,
                        )
                    except TimeoutError:
                        pass
                    continue

                self._active_job_id = job_id
                await self._process_job(job_id)
                self._active_job_id = None

                if once:
                    return
        finally:
            if self._active_job_id:
                await release_job_for_shutdown(self._active_job_id, self.worker_id)
            await close_database()
            logger.info("AI Worker stopped")

    async def _process_job(self, job_id: str) -> None:
        job = await load_claimed_job(job_id, self.worker_id)
        if job is None:
            logger.warning("Claimed job %s is no longer owned by this worker", job_id)
            return

        heartbeat = asyncio.create_task(self._heartbeat(job_id))
        generation = asyncio.create_task(self._generate(job))
        try:
            done, _pending = await asyncio.wait(
                {heartbeat, generation},
                return_when=asyncio.FIRST_COMPLETED,
            )
            if heartbeat in done and not heartbeat.result():
                generation.cancel()
                await asyncio.gather(generation, return_exceptions=True)
                logger.info("Stopped generation for job %s after its lease was lost", job_id)
                return

            result = await generation
            completed = await complete_job(job_id, self.worker_id, result)
            if completed:
                logger.info("AI job %s completed", job_id)
            else:
                logger.info("AI job %s result discarded because it is no longer active", job_id)
        except asyncio.CancelledError:
            generation.cancel()
            await asyncio.gather(generation, return_exceptions=True)
            raise
        except PermanentAIError as exc:
            generation.cancel()
            await asyncio.gather(generation, return_exceptions=True)
            logger.warning("AI job %s rejected: %s", job_id, exc)
            await fail_or_retry_job(
                job_id,
                self.worker_id,
                error_code="invalid_ai_job",
                error_message=str(exc),
                permanent=True,
            )
        except TransientAIError as exc:
            generation.cancel()
            await asyncio.gather(generation, return_exceptions=True)
            logger.warning("AI job %s will be retried: %s", job_id, exc)
            await fail_or_retry_job(
                job_id,
                self.worker_id,
                error_code="ai_generation_failed",
                error_message=str(exc),
            )
        except Exception:
            generation.cancel()
            await asyncio.gather(generation, return_exceptions=True)
            logger.exception("Unexpected error while processing AI job %s", job_id)
            await fail_or_retry_job(
                job_id,
                self.worker_id,
                error_code="worker_internal_error",
                error_message="An unexpected internal error occurred while processing the AI job.",
            )
        finally:
            heartbeat.cancel()
            await asyncio.gather(heartbeat, return_exceptions=True)

    async def _generate(self, job: AIJob) -> dict:
        if job.job_type != "decompose_project":
            raise PermanentAIError(f"Unsupported AI job type: {job.job_type}")
        return await generate_decomposition(job.input_json)

    async def _heartbeat(self, job_id: str) -> bool:
        while True:
            await asyncio.sleep(settings.ai_worker_heartbeat_seconds)
            if not await renew_lease(job_id, self.worker_id):
                return False


async def _run_worker(*, once: bool = False) -> None:
    worker = AIWorker()
    loop = asyncio.get_running_loop()
    for stop_signal in (signal.SIGINT, signal.SIGTERM):
        try:
            loop.add_signal_handler(stop_signal, worker.request_stop)
        except (NotImplementedError, RuntimeError):
            pass
    await worker.run(once=once)


def main() -> None:
    parser = argparse.ArgumentParser(description="Cadence SQLite-backed AI job worker")
    parser.add_argument("--once", action="store_true", help="Process at most one available job")
    args = parser.parse_args()
    logging.basicConfig(
        level=settings.log_level.upper(),
        format="%(asctime)s %(levelname)s %(name)s: %(message)s",
    )
    asyncio.run(_run_worker(once=args.once))


if __name__ == "__main__":
    main()
