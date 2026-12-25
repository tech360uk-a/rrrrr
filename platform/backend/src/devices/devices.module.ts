import { Module } from '@nestjs/common';
import { DevicesController, InternalDevicesController } from './devices.controller';
import { DevicesService } from './devices.service';

@Module({
  controllers: [DevicesController, InternalDevicesController],
  providers: [DevicesService],
  exports: [DevicesService],
})
export class DevicesModule {}
