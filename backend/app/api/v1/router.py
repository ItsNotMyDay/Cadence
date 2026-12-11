from fastapi import APIRouter

from app.api.v1.endpoints import ai_jobs, auth, calendar, health, planning, projects, system, tasks

api_router = APIRouter()
api_router.include_router(health.router)
api_router.include_router(auth.router)
api_router.include_router(calendar.router)
api_router.include_router(projects.router)
api_router.include_router(tasks.router)
api_router.include_router(ai_jobs.router)
api_router.include_router(planning.router)
api_router.include_router(system.router)
